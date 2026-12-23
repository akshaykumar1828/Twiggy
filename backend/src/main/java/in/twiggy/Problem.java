package in.twiggy;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.dao.DuplicateKeyException;

class Problem extends RuntimeException {
    final int status;
    Problem(String message) { this(400, message); }
    Problem(int status, String message) { super(message); this.status = status; }
    static void require(boolean valid, String message) {
        if (!valid) throw new Problem(message);
    }
}

@RestControllerAdvice
class Errors {
    @ExceptionHandler(Problem.class)
    ResponseEntity<?> problem(Problem e) {
        return ResponseEntity.status(e.status).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<?> invalid() {
        return problem(new Problem("Check the required fields and their types."));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> conflict() {
        return problem(new Problem(409, "This record already exists."));
    }
}
