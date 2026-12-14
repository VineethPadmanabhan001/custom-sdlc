package aisdlc.knowledge;

import java.util.Locale;
import java.util.Set;

/**
 * Everyday words that make poor one-word aliases (design section 14.4.4, T-4). An alias is matched as a whole word in
 * every design, so an alias such as "bucket" or "token" matches designs that have nothing to do with the skill, and each
 * false match adds questions and brief text. {@code lint-kit} warns ({@code knowledge-alias}); the skill is still used.
 *
 * <p>How the list was chosen: the words a service design uses whatever system it is about. They are the generic nouns of
 * data storage, messaging, HTTP, security, errors and scheduling, and the business nouns most designs share (order,
 * payment, customer). A system's own name ({@code s3}, {@code amq}, {@code kafka}) is not on the list: it is a good alias.
 * A phrase ("object storage") is never an everyday word. A plural matches its singular.
 */
public final class EverydayWords {

    static final Set<String> WORDS = Set.of(
            // data and storage
            "bucket", "cache", "data", "database", "document", "file", "folder", "key", "object", "record", "storage",
            "store", "table", "value",
            // messaging and events
            "channel", "event", "message", "notification", "queue", "stream", "topic",
            // calls and HTTP
            "api", "call", "client", "connection", "endpoint", "gateway", "provider", "request", "response", "server",
            "service",
            // security
            "account", "auth", "certificate", "login", "password", "role", "secret", "security", "session", "token", "user",
            // errors and resilience
            "error", "exception", "failure", "retry", "timeout",
            // work and time
            "batch", "job", "lock", "schedule", "task", "thread",
            // build and code
            "build", "class", "code", "config", "configuration", "log", "model", "test",
            // business nouns most designs share
            "customer", "order", "payment", "price", "product", "report", "status");

    /** True when the alias is one word and that word, or its singular, is on the list. Case is ignored. */
    public static boolean isEveryday(String alias) {
        if (alias == null) {
            return false;
        }
        String a = alias.strip().toLowerCase(Locale.ROOT);
        if (a.isEmpty() || a.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        if (WORDS.contains(a)) {
            return true;
        }
        if (a.endsWith("es") && WORDS.contains(a.substring(0, a.length() - 2))) {
            return true;
        }
        return a.endsWith("s") && WORDS.contains(a.substring(0, a.length() - 1));
    }

    private EverydayWords() {
    }
}
