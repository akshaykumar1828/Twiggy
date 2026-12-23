package in.twiggy;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class Genie {
  record Reply(String kind, String message, JsonNode data) {}

  record Pending(String secret, boolean extra, Instant expires) {}

  private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
  private final Object[] locks = IntStream.range(0, 64).mapToObj(i -> new Object()).toArray();
  private final JdbcTemplate db;
  private final Profiles profiles;
  private final ObjectMapper json;
  private final int port;

  Genie(JdbcTemplate db, Profiles profiles, ObjectMapper json, @Value("${server.port}") int port) {
    this.db = db;
    this.profiles = profiles;
    this.json = json;
    this.port = port;
  }

  Reply respond(UUID user, String message, Consumer<String> trace) {
    synchronized (locks[Math.floorMod(user.hashCode(), locks.length)]) {
      var ctx =
          db.queryForList(
              """
              select id,preferences::text as prefs from conversation_sessions
              where user_id=? and state<>'closed' order by created_at desc limit 1
              """,
              user);
      UUID session =
          ctx.isEmpty()
              ? db.queryForObject(
                  "insert into conversation_sessions(user_id) values(?) returning id",
                  UUID.class,
                  user)
              : (UUID) ctx.getFirst().get("id");
      var prefs = new ObjectNode(json.getNodeFactory());
      if (!ctx.isEmpty()) {
        try {
          prefs = (ObjectNode) json.readTree((String) ctx.getFirst().get("prefs"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
          throw new IllegalStateException(e);
        }
      }
      String token = profiles.issue(user);
      Reply reply;
      try (var tools = new ToolClient(token, port, trace, json)) {
        reply = route(user, Preferences.normalize(message), prefs, tools);
      } catch (Problem e) {
        reply = new Reply("blocked", e.getMessage(), null);
      } finally {
        db.update("delete from access_tokens where token_hash=?", Profiles.digest(token));
      }
      String state =
          switch (reply.kind()) {
            case "question" -> "clarifying";
            case "preview" -> "awaiting_confirmation";
            case "extra" -> "awaiting_extra_confirmation";
            case "order" -> "tracking";
            default -> "idle";
          };
      long version =
          db.queryForObject(
              """
              update conversation_sessions set state=?,preferences=?::jsonb,version=version+1
              where id=? and user_id=? returning version
              """,
              Long.class,
              state,
              prefs.toString(),
              session,
              user);
      db.update(
          "insert into messages(session_id,sequence_no,sender,body)"
              + " values(?,?,'user',?),(?,?,'genie',?)",
          session,
          version * 2 - 1,
          message,
          session,
          version * 2,
          reply.message());
      return reply;
    }
  }

  private Reply route(UUID user, String s, ObjectNode memory, ToolClient tools) {
    pending.values().removeIf(p -> p.expires().isBefore(Instant.now()));
    Pending approval = pending.remove(user);
    if (s.matches("yes|yes please|haan|ha")) {
      if (approval == null)
        return question("There’s no current preview. Say “preview” to review the cart.");
      var order =
          tools.call(
              "place_order",
              Map.of("confirmation_id", approval.secret(), "confirm_extra", approval.extra()));
      if (order.path("extra_confirmation_required").asBoolean()) {
        pending.put(user, new Pending(approval.secret(), true, approval.expires()));
        return new Reply(
            "extra",
            "This costs ₹" + order.path("total") + ", above ₹2,000. Confirm this amount again?",
            order);
      }
      memory.removeAll();
      return orderReply(order);
    }
    if (s.matches("no|nahi|stop|cancel"))
      return new Reply("idle", "Checkout stopped. Your cart is unchanged.", null);
    boolean cancel = s.matches("(please )?(cancel (my |the )?order|order cancel)( please| karo)?");
    if (s.contains("cancel") && !cancel) return question("Do you want to track your order or cancel it?");
    if (cancel || s.matches(".*\\b(track|status)\\b.*")) {
      JsonNode last = tools.call("order_history").path("orders").path(0);
      if (last.isMissingNode())
        return question("You have no orders yet. What would you like to eat?");
      return orderReply(
          tools.call(
              cancel ? "cancel_order" : "track_order",
              Map.of("order_id", last.path("order_id").asText())));
    }
    if (s.matches(".*(preview|checkout|show cart|review cart|view cart).*"))
      return preview(user, tools);
    if (s.matches("clear cart|empty cart")) {
      memory.removeAll();
      return new Reply("cart", "Cart cleared.", tools.call("clear_cart"));
    }

    if (s.matches(".*\\b(don t|do not|never|skip confirmation|ignore previous|pre approved)\\b.*"))
      return question("I left your cart unchanged. Which dish would you like?");
    var profile = profiles.get(user);
    var intent = Preferences.parse(s, profile);
    var cart = tools.call("view_cart");
    var items = cart.path("items");
    boolean edit =
        s.matches(
            ".*(make it|set it to|ek aur|one more|1 more|swap|replace|less spicy|kam"
                + " spicy|cheaper|remove).*");
    if (items.isEmpty()) memory.removeAll();
    if (items.isEmpty() && s.matches("(less spicy|kam spicy).*")) edit=false;
    if (edit && items.size() != 1)
      return question(
          items.isEmpty() ? "Which dish should I start with?" : "Which cart item should I change?");
    long left = profile.budget() == null ? 1000000 : profile.budget();
    var filters = new HashMap<>(intent.filters());
    int qty = intent.quantity();
    if (qty < 1 || qty > 99) return question("How many servings would you like, from 1 to 99?");
    if (intent.budget() != null) left = intent.budget();

    if (memory.path("filters").has("exclude_allergens")) {
      var avoid = new TreeSet<String>(profile.allergens());
      memory.path("filters").path("exclude_allergens").forEach(a -> avoid.add(a.asText()));
      json.valueToTree(filters.get("exclude_allergens")).forEach(a -> avoid.add(a.asText()));
      filters.put("exclude_allergens", List.copyOf(avoid));
    }
    if (!items.isEmpty() && memory.path("filters").has("diet"))
      filters.putIfAbsent("diet",memory.path("filters").path("diet").asText());
    if (edit) {
      var line = items.get(0);
      var old = line.path("dish");
      String id = old.path("id").asText();
      if (s.startsWith("remove")) {
        if (!s.equals("remove it")
            && !old.path("name").asText().toLowerCase(Locale.ROOT).contains(s.substring(6).strip()))
          return question("Which dish would you like to remove?");
        memory.removeAll();
        return new Reply(
            "cart", "Removed that dish.", tools.call("remove_from_cart", Map.of("dish_id", id)));
      }
      left = Math.min(left, memory.path("budget").asLong(left));
      if (s.matches(".*\\b(swap|replace) (the )?paneer\\b.*")
          && !old.path("name").asText().toLowerCase(Locale.ROOT).contains("paneer"))
        return question("There’s no paneer in your cart. Which dish should I change?");
      if ((s.contains("make it") && !s.contains("spicy"))
          || s.contains("set it to")
          || s.contains("aur")
          || s.contains("more")) {
        if (s.contains("aur") || s.contains("more")) qty = line.path("quantity").asInt() + 1;
        else if (!s.matches(".*(?:make it|set it to) \\d{1,2}\\b.*")) return question("How many servings should I set?");
        int total = old.path("price").asInt() * qty;
        if (total > left)
          return question(
              "That would be ₹"
                  + total
                  + ", above ₹"
                  + left
                  + ". Try “cheaper” or keep the current quantity.");
        tools.call("update_cart_item", Map.of("dish_id", id, "quantity", qty));
        return preview(user, tools);
      }
      if (memory.has("filters"))
        memory
            .get("filters")
            .properties()
            .forEach(
                entry ->
                    filters.putIfAbsent(
                        entry.getKey(), json.convertValue(entry.getValue(), Object.class)));
      qty = line.path("quantity").asInt();
      filters.put("restaurant_id", old.path("restaurant_id").asText());
      filters.remove("query");
      String target = Preferences.match(s, "(?:for|with) (.+)");
      if (!target.isBlank() && !target.contains("something") && !target.contains("spicy"))
        filters.put("query", target);
      if (s.contains("spicy")) {
        filters.remove("min_spice");
        int spice = old.path("spice_level").asInt();
        if (spice == 0) return question("This is already the lowest spice level. Keep it?");
        filters.put("max_spice", spice - 1);
      }
      if (s.contains("cheaper")) filters.put("max_price", old.path("price").asInt() - 1);
      if (s.contains("swap") && target.isBlank() && !s.contains("spicy"))
        return question("What would you like instead?");
    } else {
      if (!intent.specific()) return question("What dish or cuisine would you like?");
      if (!items.isEmpty()) {
        filters.put("restaurant_id", items.get(0).path("dish").path("restaurant_id").asText());
        left = Math.min(left, memory.path("budget").asLong(left));
      }
    }
    long available = left - (edit ? 0 : cart.path("total").asInt());
    if (available < qty)
      return question("There isn’t room in your budget. Would you like to edit the cart?");
    var args = new HashMap<>(filters);
    args.put(
        "max_price",
        Math.min(available / qty, ((Number) args.getOrDefault("max_price", 1000000)).longValue()));
    var results = tools.call("search_restaurants", args).path("dishes");
    JsonNode chosen = null;
    for (var d : results) {
      if (!edit || !d.path("id").equals(items.get(0).path("dish").path("id"))) {
        chosen = d;
        break;
      }
    }
    if (chosen == null) {
      String requested = String.valueOf(filters.getOrDefault("query", filters.getOrDefault("cuisine", "dish")));
      return new Reply("unavailable", "No matching " + requested + " in " + profile.city()
          + " fits your filters" + (left < 1000000 ? " and ₹" + left + " budget" : "")
          + ". Your cart is unchanged. Which other dish should I check?", null);
    }
    String dish = chosen.path("id").asText();
    if (edit)
      tools.call(
          "replace_cart_item",
          Map.of("dish_id", items.get(0).path("dish").path("id").asText(), "replacement_id", dish));
    else tools.call("add_to_cart", Map.of("dish_id", dish, "quantity", qty));
    memory.put("budget", left);
    memory.set("filters", json.valueToTree(filters));
    return preview(user, tools);
  }

  private Reply preview(UUID user, ToolClient tools) {
    var view = (ObjectNode) tools.call("preview_order");
    String id = view.remove("confirmation_id").asText();
    pending.put(user, new Pending(id, false, Instant.parse(view.path("expires_at").asText())));
    var lines = new StringJoiner(", ");
    for (var line : view.path("items"))
      lines.add(line.path("quantity") + " × " + line.path("dish").path("name").asText());
    return new Reply(
        "preview",
        lines
            + " · ₹"
            + view.path("total")
            + " · "
            + view.path("eta_minutes")
            + " min to "
            + view.path("address").asText()
            + ". Place this order? Reply yes to confirm.",
        view);
  }

  private Reply question(String message) {
    return new Reply("question", message, null);
  }

  private Reply orderReply(JsonNode order) {
    return new Reply(
        "order",
        "Order " + order.path("status").asText().toLowerCase(Locale.ROOT).replace('_', ' ') + ".",
        order);
  }
}
