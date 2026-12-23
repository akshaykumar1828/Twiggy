package in.twiggy;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.*;
import org.springframework.security.web.csrf.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Security {
    @Bean
    SecurityFilterChain web(HttpSecurity http, Profiles profiles) throws Exception {
        return http.csrf(c -> c.ignoringRequestMatchers(r ->
                        r.getRequestURI().equals("/api/eval/token") || r.getRequestURI().equals("/mcp") ||
                        r.getRequestURI().equals("/api/chat") && r.getHeader("Authorization")!=null))
                .requestCache(c -> c.disable()).logout(c -> c.disable())
                .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives(
                        "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'")))
                .addFilterAfter(new Identity(profiles), CsrfFilter.class)
                .authorizeHttpRequests(c -> c.anyRequest().permitAll()).build();
    }

    private static class Identity extends OncePerRequestFilter {
        private final Profiles profiles;
        private final Map<String,Integer> requests = new ConcurrentHashMap<>();
        private long minute;
        Identity(Profiles profiles) { this.profiles=profiles; }

        private synchronized boolean limited(String ip) {
            long now=System.currentTimeMillis()/60000;
            if (now!=minute) { minute=now; requests.clear(); }
            return requests.merge(ip,1,Integer::sum)>90;
        }

        @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                throws ServletException,IOException {
            String path=req.getRequestURI();
            boolean mcp=path.equals("/mcp");
            boolean open=Set.of("/api/csrf","/api/options","/api/login","/api/signup","/api/eval/token").contains(path);
            if (open && req.getMethod().equals("POST") && limited(req.getRemoteAddr())) {
                res.sendError(429);
                return;
            }
            if (mcp || path.startsWith("/api/") && !open) {
                String auth=req.getHeader("Authorization");
                UUID user=null;
                if (mcp || auth!=null) {
                    if ((mcp || path.equals("/api/chat")) && auth!=null && auth.startsWith("Bearer "))
                        user=profiles.authenticate(auth.substring(7));
                } else if (req.getSession(false)!=null) {
                    user=(UUID)req.getSession().getAttribute("account");
                }
                if (user==null) {
                    if (mcp) res.setHeader("WWW-Authenticate","Bearer");
                    res.setStatus(401);
                    res.setContentType("application/json");
                    res.getWriter().write("{\"error\":\"Sign in required.\"}");
                    return;
                }
                req.setAttribute("user",user);
            }
            chain.doFilter(req,res);
        }
    }
}
