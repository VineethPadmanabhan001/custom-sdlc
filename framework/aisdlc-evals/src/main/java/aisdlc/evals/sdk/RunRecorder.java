package aisdlc.evals.sdk;

import aisdlc.runner.PendingPermission;
import aisdlc.runner.RunEvents;
import aisdlc.runner.RunView;
import aisdlc.runner.UsageLine;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What an SDK eval run keeps of the runner's events (spec 12.1): the answers it met, the usage line of each session, and, for
 * {@code permissions.jsonl}, each request the guards refused. Its methods run on the runner's one event thread.
 */
final class RunRecorder implements RunEvents {

    /** One answer met: the view when its status, answer kind or step changed. */
    record Met(String at, String status, String kind, Integer stage, String step, String agent, String detail) {
    }

    private final EvalPermissionBroker permissions;
    private final List<Met> answers = new CopyOnWriteArrayList<>();
    private final List<UsageLine> usage = new CopyOnWriteArrayList<>();
    private String last;

    RunRecorder(EvalPermissionBroker permissions) {
        this.permissions = Objects.requireNonNull(permissions, "permissions");
    }

    @Override
    public void answer(String feature, RunView view) {
        String key = view.status() + "|" + view.answerKind() + "|" + view.stepId();
        if (key.equals(last)) {
            return;
        }
        last = key;
        String detail = view.reason();
        if (view.answer() != null) {
            if (view.answer().human != null) {
                detail = view.answer().human.action;
            } else if (view.answer().stop != null) {
                detail = view.answer().stop.kind;
            } else if (detail == null) {
                detail = view.answer().message;
            }
        }
        answers.add(new Met(Instant.now().toString(), view.status().name(), view.answerKind(),
                view.answer() == null ? null : view.answer().stage, view.stepId(), view.agent(), detail));
    }

    @Override
    public void permission(String feature, PendingPermission permission) {
        permissions.decidedBefore(permission);
    }

    @Override
    public void usage(String feature, UsageLine line) {
        usage.add(line);
    }

    List<Met> answers() {
        return new ArrayList<>(answers);
    }

    List<UsageLine> usageLines() {
        return new ArrayList<>(usage);
    }
}
