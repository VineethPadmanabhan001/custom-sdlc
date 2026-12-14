package aisdlc.knowledge;

/**
 * One problem in a microskill or a {@code knowledge/} folder.
 *
 * @param code    one of {@link KnowledgeCodes}
 * @param message what is wrong, in plain words
 */
public record Problem(String code, String message) {

    @Override
    public String toString() {
        return code + ": " + message;
    }
}
