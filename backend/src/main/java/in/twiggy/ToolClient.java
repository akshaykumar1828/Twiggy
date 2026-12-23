package in.twiggy;

import com.fasterxml.jackson.databind.*;
import io.modelcontextprotocol.client.*;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.*;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;

final class ToolClient implements AutoCloseable {
  private final McpSyncClient client;
  private final Consumer<String> trace;
  private final ObjectMapper json;

  ToolClient(String token, int port, Consumer<String> trace, ObjectMapper json) {
    this.trace = trace;
    this.json = json;
    var transport =
        HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
            .endpoint("/mcp")
            .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + token))
            .build();
    client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(8)).build();
  }

  JsonNode call(String name, Map<String, Object> args) {
    if (!client.isInitialized()) client.initialize();
    trace.accept(name);
    var result = client.callTool(CallToolRequest.builder().name(name).arguments(args).build());
    if (Boolean.TRUE.equals(result.isError())) {
      if (result.content().getFirst() instanceof TextContent t) throw new Problem(t.text());
      throw new Problem("Could not complete " + name + ".");
    }
    return json.valueToTree(result.structuredContent());
  }

  JsonNode call(String name) {
    return call(name, Map.of());
  }

  public void close() {
    client.close();
  }
}
