package in.twiggy;

import java.util.*;
import java.util.regex.*;

record Preferences(Map<String, Object> filters, int quantity, Integer budget, boolean specific) {
  private static final List<String> CUISINES =
      List.of(
          "north indian",
          "south indian",
          "street food",
          "chinese",
          "desserts",
          "seafood",
          "healthy");
  private static final List<String> FOODS =
      List.of(
          "hyderabadi chicken biryani", "chicken biryani", "egg biryani", "mutton biryani",
          "veg dum biryani", "paneer butter masala", "kadai paneer", "chilli paneer",
          "mysore masala dosa", "jeera rice", "lemon rice", "peanut chikki", "pani puri",
          "medu vada", "dabeli", "vada pav", "chole bhature", "dal makhani", "butter chicken",
          "veg manchurian", "fish fry", "rasmalai", "brownie", "gulab jamun", "khichdi",
          "paneer biryani",
          "egg fried rice",
          "prawn curry",
          "pav bhaji",
          "masala dosa",
          "fried rice",
          "biryani",
          "dosa",
          "paneer",
          "paratha",
          "idli",
          "thali",
          "chicken",
          "salad",
          "noodles",
          "rice",
          "chaat");
  private static final Map<String, String> ALLERGENS =
      Map.of(
          "peanut",
          "peanuts?|moongfali",
          "tree_nut",
          "tree nuts?|cashews?|almonds?",
          "shellfish",
          "shellfish|prawns?|shrimp|crab",
          "dairy",
          "dairy|milk",
          "soy",
          "soy|soya",
          "gluten",
          "gluten",
          "egg",
          "eggs?");
  private static final List<String> NUMBERS =
      List.of(
          "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten");

  static String normalize(String text) {
    String s =
        text.toLowerCase(Locale.ROOT)
            .replaceAll("(?<=\\d),(?=\\d{3}\\b)", "")
            .replaceAll("[^a-z0-9₹ ]", " ")
            .replaceAll(" +", " ")
            .strip()
            .replaceAll("\\bbiryanis\\b", "biryani")
            .replaceAll("\\bdosas\\b", "dosa");
    for (int i = 1; i < NUMBERS.size(); i++)
      s = s.replaceAll("\\b" + NUMBERS.get(i) + "\\b", Integer.toString(i));
    return s.replaceFirst("^do (?=dosa|paneer|plate|biryani)", "2 ").replaceFirst("^ek ", "1 ");
  }

  static String match(String text, String pattern) {
    var m = Pattern.compile(pattern).matcher(text);
    return m.find() ? m.group(1) : "";
  }

  static Preferences parse(String text, Profiles.Profile p) {
    var f = new HashMap<String, Object>();
    if (text.matches(".*\\b(?:vegan|kosher|halal)\\b.*"))
      throw new Problem("I can’t verify that diet from these menu labels.");
    if (text.matches(".*\\b(?:no|without|avoid|allergic to) (?!(?:nuts?|tree nuts?|peanuts?|moongfali|shellfish|prawns?|shrimp|crab|dairy|milk|soy|soya|gluten|eggs?|cashews?|almonds?|spice)\\b).*"))
      throw new Problem("I can’t verify that exclusion. Please check the declared allergens.");
    String price =
        match(text, "(?:under|below|within|budget(?: of)?|upto|up to|₹) *₹? *(\\d{1,7})\\b");
    if (price.isEmpty()) price = match(text, "(\\d{1,7}) *(?:ke andar|rupees|rs\\b)");
    if (!price.isEmpty() && text.matches(".*\\b"+price+" *min.*") && !text.contains("₹"+price))
      price = "";
    Integer budget = p.budget();
    if (!price.isEmpty())
      budget = Math.min(Integer.parseInt(price), budget == null ? Integer.MAX_VALUE : budget);
    String minutes = match(text, "(\\d{1,4}) *min");
    if (!minutes.isEmpty()) f.put("max_eta_minutes", Integer.parseInt(minutes));
    String count =
        match(
            text,
            "(?:^|order |add |for |make it |set it to |quantity )(\\d{1,2})\\b(?! *(?:ke"
                + " andar|min|rupees|rs))");
    int quantity = count.isEmpty() ? 1 : Integer.parseInt(count);
    if (text.matches(".*\\beggetarian\\b.*")) f.put("diet","eggetarian");
    if (text.matches(".*\\b(jain|veg|vegetarian)\\b.*") && !text.contains("non veg"))
      f.put("diet", text.contains("jain") ? "jain" : "veg");
    if (text.matches(".*(less spicy|mild|kam spicy|not spicy|light|no spice).*"))
      f.put("max_spice", 2);
    else if (text.contains("spicy") || text.contains("teekha")) f.put("min_spice", 4);
    List<String> avoid = new ArrayList<>(p.allergens());
    for (var item : ALLERGENS.entrySet()) {
      String food = "(?:" + item.getValue() + ")";
      if (text.matches(
          ".*\\b(?:(?:no|without|avoid|allergic to) " + food + "|" + food + " (?:free|nahi))\\b.*"))
        avoid.add(item.getKey());
    }
    if (text.matches(".*\\b(?:no nuts|nut free|without nuts)\\b.*"))
      avoid.addAll(List.of("peanut", "tree_nut"));
    if (!avoid.isEmpty()) f.put("exclude_allergens", avoid.stream().distinct().sorted().toList());
    CUISINES.stream().filter(text::contains).findFirst().ifPresent(c -> f.put("cuisine", c));
    if (text.contains("dessert") || text.contains("sweet")) f.put("cuisine", "desserts");
    if (text.contains("indian") && !f.containsKey("cuisine")) f.put("cuisine", "indian");
    String venue = match(text, "\\bfrom ([a-z ]+? \\d+)\\b");
    if (!venue.isEmpty()) f.put("query", venue);
    else
      FOODS.stream()
          .filter(
              food ->
                  text.contains(food)
                      && !text.contains("no " + food)
                      && !text.contains("without " + food))
          .findFirst()
          .ifPresent(food -> f.put("query", food));
    boolean specific =
        f.keySet().stream().anyMatch(k -> !k.equals("exclude_allergens"))
            || !price.isEmpty()
            || text.matches(".*\\b(food|dinner|lunch|breakfast|khana|recommend)\\b.*");
    return new Preferences(f, quantity, budget, specific);
  }
}
