package stirling.software.proprietary.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

class AccessDeniedExceptionHandlerTest {

    private final MockMvc mockMvc =
            MockMvcBuilders.standaloneSetup(new RefusingController())
                    .setControllerAdvice(new CatchAllHandler(), new AccessDeniedExceptionHandler())
                    .build();

    @Test
    void refusedRequestIsForbiddenNotAServerError() throws Exception {
        mockMvc.perform(get("/refused"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.path").value("/refused"));
    }

    @RestController
    static class RefusingController {
        @GetMapping("/refused")
        String refused() {
            throw new AuthorizationDeniedException(
                    "Access Denied", new AuthorizationDecision(false));
        }
    }

    /** Stands in for the general handler in core, which also accepts every RuntimeException. */
    @RestControllerAdvice
    static class CatchAllHandler {
        @ExceptionHandler(RuntimeException.class)
        ResponseEntity<Void> handle(RuntimeException ex) {
            return ResponseEntity.internalServerError().build();
        }
    }
}
