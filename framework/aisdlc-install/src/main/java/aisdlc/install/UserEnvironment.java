package aisdlc.install;

/**
 * The developer's user-level environment variables (the Windows registry key {@code HKCU\Environment}). Setup is the
 * only code that writes through it, and only {@code Path}, {@code COPILOT_AUTO_UPDATE} (DD-23) and, when the developer
 * asks with {@code --user-home}, {@code AISDLC_USER_HOME} (D-090). Every test passes
 * {@link MemoryUserEnvironment}; the eval uses {@link FileUserEnvironment}; only {@link WindowsUserEnvironment} touches
 * the real registry.
 */
public interface UserEnvironment {

    /** The user-level value as stored (not expanded), or null when the variable is not set. */
    String get(String name);

    /** Sets the user-level value. A value with {@code %} references is stored as an expandable string. */
    void set(String name, String value);

    /** A short name for messages: where the variables go. */
    String describe();
}
