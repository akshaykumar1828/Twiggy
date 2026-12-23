package in.twiggy;

import java.util.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.*;
import io.modelcontextprotocol.server.transport.*;
import io.modelcontextprotocol.spec.McpSchema.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.*;

@Configuration
class McpEndpoint {
    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> endpoint(
            @Value("${PUBLIC_ORIGIN:${RENDER_EXTERNAL_URL:http://localhost:8080}}") String origin) {
        var validator=DefaultServerTransportSecurityValidator.builder().allowedOrigin(origin).build();
        var servlet=HttpServletStatelessServerTransport.builder().messageEndpoint("/mcp")
                .contextExtractor(req -> McpTransportContext.create(Map.of("user",req.getAttribute("user"))))
                .maxRequestSize(65536).securityValidator(validator).build();
        return new ServletRegistrationBean<>(servlet,"/mcp");
    }

    @Bean
    McpStatelessSyncServer mcpServer(ServletRegistrationBean<HttpServletStatelessServerTransport> endpoint,
                                     Commerce commerce,ObjectMapper json) {
        var server=McpServer.sync(endpoint.getServlet()).serverInfo("Twiggy","0.1.0")
                .capabilities(ServerCapabilities.builder().tools(false).build());
        for (var spec:Tools.ALL) {
            var props=new LinkedHashMap<String,Object>();
            spec.fields().forEach(key -> props.put(key,Tools.field(key)));
            var tool=Tool.builder().name(spec.name()).description(spec.description())
                    .inputSchema(new JsonSchema("object",props,spec.required(),false,null,null))
                    .outputSchema(Tools.output(spec)).build();
            server.toolCall(tool,(ctx,request)->{
                try {
                    var args=request.arguments()==null?Map.<String,Object>of():request.arguments();
                    var output=commerce.call((UUID)ctx.get("user"),spec.name(),args);
                    return CallToolResult.builder().structuredContent(output)
                            .addTextContent(json.writeValueAsString(output)).isError(false).build();
                } catch (Problem p) {
                    return CallToolResult.builder().isError(true).addTextContent(p.getMessage()).build();
                } catch (JsonProcessingException ex) {
                    throw new IllegalStateException("Failed to serialize tool response",ex);
                }
            });
        }
        return server.build();
    }
}
