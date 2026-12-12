package aisdlc.install;

import java.util.List;
import java.util.Locale;

/** Lists the running Copilot CLI processes ({@code update} refuses while one runs). Tests pass a fake. */
@FunctionalInterface
public interface ProcessLister {

    /** One process: its ID and its program's file name. */
    record Proc(long pid, String name) { }

    /** The running processes whose program is {@code copilot} (any extension). */
    List<Proc> copilotProcesses();

    static ProcessLister system() {
        return () -> {
            long self = ProcessHandle.current().pid();
            return ProcessHandle.allProcesses()
                    .filter(h -> h.pid() != self)
                    .map(h -> new Proc(h.pid(), h.info().command().map(ProcessLister::baseName).orElse("")))
                    .filter(p -> isCopilot(p.name()))
                    .toList();
        };
    }

    static boolean isCopilot(String fileName) {
        String n = fileName.toLowerCase(Locale.ROOT);
        return n.equals("copilot") || n.equals("copilot.exe");
    }

    private static String baseName(String command) {
        int i = Math.max(command.lastIndexOf('\\'), command.lastIndexOf('/'));
        return i >= 0 ? command.substring(i + 1) : command;
    }
}
