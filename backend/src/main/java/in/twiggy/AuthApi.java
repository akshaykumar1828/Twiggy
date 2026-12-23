package in.twiggy;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class AuthApi {
    private final Profiles profiles;
    AuthApi(Profiles profiles) { this.profiles=profiles; }
    record Credentials(@NotBlank @Email @Size(max=254) String email,
                       @NotBlank @Size(max=72) String password, Profiles.Input profile) {}

    @GetMapping("/csrf") Map<String,String> csrf(CsrfToken token) { return Map.of("token",token.getToken()); }
    @GetMapping("/options") Object options() { return profiles.options(); }
    @GetMapping("/profile") Object profile(@RequestAttribute UUID user) { return profiles.get(user); }
    @PutMapping("/profile") Object update(@RequestAttribute UUID user,@RequestBody Profiles.Input input) {
        return profiles.update(user,input);
    }

    @PostMapping("/eval/token") Map<String,String> evaluate(@RequestBody Profiles.Input input) {
        return Map.of("token",profiles.issue(profiles.create(null,null,input,true)));
    }

    @PostMapping("/signup") Object signup(@Valid @RequestBody Credentials data,HttpServletRequest request) {
        return establish(profiles.create(data.email(),data.password(),data.profile(),false),request);
    }

    @PostMapping("/login") Object login(@Valid @RequestBody Credentials data,HttpServletRequest request) {
        return establish(profiles.login(data.email(),data.password()),request);
    }

    private Object establish(UUID user,HttpServletRequest request) {
        if (request.getSession(false)!=null) request.getSession().invalidate();
        request.getSession(true).setAttribute("account",user);
        return profiles.get(user);
    }

    @PostMapping("/logout") void logout(HttpSession session) { session.invalidate(); }
}
