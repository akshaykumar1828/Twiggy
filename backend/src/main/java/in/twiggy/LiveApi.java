package in.twiggy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import org.slf4j.*;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class LiveApi {
  private static final Logger log = LoggerFactory.getLogger(LiveApi.class);
  private final Genie genie;
  private final Commerce commerce;

  LiveApi(Genie genie, Commerce commerce) {
    this.genie = genie;
    this.commerce = commerce;
  }

  record Message(@NotBlank @Size(max = 500) String message) {}

  @PostMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter chat(@RequestAttribute UUID user, @Valid @RequestBody Message input) {
    return stream(
        events -> {
          var reply =
              genie.respond(
                  user, input.message(), tool -> send(events, "tool", Map.of("name", tool)));
          send(events, "reply", reply);
        });
  }

  @GetMapping(value = "/api/orders/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter events(@RequestAttribute UUID user, @PathVariable UUID id) {
    return stream(
        events -> {
          String status = "";
          while (!Set.of("DELIVERED", "CANCELLED").contains(status)) {
            var order = commerce.call(user, "track_order", Map.of("order_id", id.toString()));
            if (!order.get("status").equals(status)) {
              status = (String) order.get("status");
              send(events, "order", order);
            }
            if (Set.of("DELIVERED", "CANCELLED").contains(status)) return;
            try {
              Thread.sleep(2000);
            } catch (InterruptedException stopped) {
              Thread.currentThread().interrupt();
              return;
            }
          }
        });
  }

  private SseEmitter stream(Consumer<SseEmitter> work) {
    var events = new SseEmitter(120000L);
    Thread task =
        Thread.startVirtualThread(
            () -> {
              try {
                work.accept(events);
                events.complete();
              } catch (UncheckedIOException disconnected) {
                log.debug("Stream disconnected");
              } catch (RuntimeException e) {
                if (!(e instanceof Problem)) log.error("Stream failed", e);
                String message =
                    e instanceof Problem
                        ? e.getMessage()
                        : "Service unavailable. Check your cart and orders before retrying.";
                try {
                  send(events, "failure", Map.of("message", message));
                  events.complete();
                } catch (UncheckedIOException disconnected) {
                  log.debug("Stream closed during error response");
                }
              }
            });
    events.onCompletion(task::interrupt);
    return events;
  }

  private static void send(SseEmitter events, String name, Object data) {
    try {
      events.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
