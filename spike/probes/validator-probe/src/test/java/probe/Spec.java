package probe;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Loads the contract copied into src/test/resources/openapi/. */
public final class Spec {

    private Spec() {
    }

    public static String load() {
        try (InputStream in = Spec.class.getResourceAsStream("/openapi/orders-api.yaml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
