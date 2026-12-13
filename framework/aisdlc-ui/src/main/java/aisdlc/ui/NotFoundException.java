package aisdlc.ui;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A repo, feature or item that a URL names and the UI does not have: {@code 404}, shown by
 * {@code templates/error/404.html}. The message is for the log only; the page shows none (section 8.2).
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
public final class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
