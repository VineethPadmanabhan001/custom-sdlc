package aisdlc.copilot;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

/**
 * Picks the engine adapter by {@code ui.sdk} (section 5.1). The adapters are found with {@link ServiceLoader}
 * ({@link CopilotEngineProvider}), so this module and the runner depend on none of them. The caller reads the settings,
 * so this module does not depend on the UI.
 */
public final class EngineFactory {

    private EngineFactory() {
    }

    /** {@link #create(String, EngineConnection, ClassLoader)} with this class's loader (the UI jar's). */
    public static CopilotEngine create(String sdk, EngineConnection connection) {
        return create(sdk, connection, EngineFactory.class.getClassLoader());
    }

    /**
     * A new engine from the provider whose {@link CopilotEngineProvider#sdk()} is {@code sdk}. Starts nothing.
     *
     * @throws EngineException {@code NOT_FOUND} when no provider answers to {@code sdk}, naming {@code ui.sdk} and
     *                         {@code aisdlc doctor --probe}; {@code MIRROR_NEEDS_CURRENT} for a {@code mirror} connection
     *                         with any SDK but {@code current}; {@code START_FAILED} when two providers answer, or the
     *                         provider fails
     */
    public static CopilotEngine create(String sdk, EngineConnection connection, ClassLoader loader) {
        if (connection == null) {
            throw new IllegalArgumentException("an engine needs a connection");
        }
        String wanted = sdk == null ? "" : sdk.strip().toLowerCase(Locale.ROOT);
        if (connection.isMirror() && !CopilotEngineProvider.CURRENT.equals(wanted)) {
            throw EngineLocator.mirrorNeedsCurrent(wanted);
        }
        Found found = providers(loader);
        List<CopilotEngineProvider> matches = new ArrayList<>();
        for (CopilotEngineProvider p : found.providers) {
            if (wanted.equals(p.sdk())) {
                matches.add(p);
            }
        }
        if (matches.isEmpty()) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, noProvider(wanted, found));
        }
        if (matches.size() > 1) {
            List<String> names = new ArrayList<>();
            matches.forEach(p -> names.add(p.getClass().getName()));
            throw new EngineException(EngineException.Kind.START_FAILED, "more than one engine adapter answers to ui.sdk '"
                    + wanted + "' (" + String.join(", ", names) + "); the UI jar is built wrong");
        }
        CopilotEngineProvider provider = matches.get(0);
        CopilotEngine engine;
        try {
            engine = provider.create(connection);
        } catch (EngineException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            throw new EngineException(EngineException.Kind.START_FAILED,
                    "the " + wanted + " engine adapter could not be made: " + e, e);
        }
        if (engine == null) {
            throw new EngineException(EngineException.Kind.START_FAILED,
                    "the " + wanted + " engine adapter made no engine");
        }
        return engine;
    }

    /** The {@code ui.sdk} values the adapters on this class path answer to, in the order found. */
    public static List<String> available() {
        return available(EngineFactory.class.getClassLoader());
    }

    public static List<String> available(ClassLoader loader) {
        List<String> out = new ArrayList<>();
        for (CopilotEngineProvider p : providers(loader).providers) {
            if (!out.contains(p.sdk())) {
                out.add(p.sdk());
            }
        }
        return out;
    }

    private record Found(List<CopilotEngineProvider> providers, List<String> errors) {
    }

    /** Every provider that loads; a provider that fails to load is noted and skipped, so the others still work. */
    private static Found providers(ClassLoader loader) {
        List<CopilotEngineProvider> providers = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Iterator<CopilotEngineProvider> it = ServiceLoader.load(CopilotEngineProvider.class, loader).iterator();
        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    break;
                }
                CopilotEngineProvider p = it.next();
                if (p.sdk() != null) {
                    providers.add(p);
                }
            } catch (ServiceConfigurationError | LinkageError e) {
                errors.add(String.valueOf(e.getMessage()));
            }
        }
        return new Found(providers, errors);
    }

    private static String noProvider(String wanted, Found found) {
        List<String> have = new ArrayList<>();
        found.providers.forEach(p -> {
            if (!have.contains(p.sdk())) {
                have.add(p.sdk());
            }
        });
        StringBuilder m = new StringBuilder();
        m.append("no engine adapter answers to ui.sdk '").append(wanted).append("'");
        m.append(have.isEmpty() ? "; this build has none" : "; this build has: " + String.join(", ", have));
        if (!found.errors.isEmpty()) {
            m.append(" (could not load: ").append(String.join("; ", found.errors)).append(")");
        }
        m.append(". Run `aisdlc doctor --probe`, which sets ui.sdk for the installed Copilot CLI");
        if (!have.isEmpty()) {
            m.append(", or set ui.sdk to ").append(String.join(" or ", have)).append(" in platform.yaml");
        }
        m.append('.');
        return m.toString();
    }
}
