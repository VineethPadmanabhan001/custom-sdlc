package aisdlc.ui.web.stages;

import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.ItemView;
import aisdlc.runner.activity.RunActivity;
import aisdlc.ui.web.live.LiveController;
import java.util.List;

/**
 * "Agent activity" on the current stage's page (UI redesign plan, step 3a): who works, its last steps, and the requests
 * that wait. It is a snapshot; while the run is active the page also opens the run's stream ({@code live.js}), and only
 * then, because a browser allows six connections to one host.
 *
 * @param working   true while an agent's session runs
 * @param agent     the newest agent of the run, or null when none ran since the UI started
 * @param items     its last steps, oldest first
 * @param lastSeq   the last item's number, where the stream goes on
 * @param approvals the requests that wait
 * @param noAgent   why no agent works in this stage, or null
 */
public record StageActivity(boolean working, AgentView agent, List<ItemView> items, long lastSeq,
                            List<LiveController.Approval> approvals, String noAgent) {

    /** How many steps the card shows. */
    public static final int ITEMS = 6;

    public static StageActivity of(StageRunner runner, String feature, RunView view, List<LiveController.Approval> waiting,
                                   String noAgent) {
        boolean working = view.status() == RunView.Status.AGENT_RUNNING
                || view.status() == RunView.Status.WAITING_FOR_APPROVAL;
        RunActivity a = runner == null ? null : runner.activity(feature);
        if (a == null) {
            return new StageActivity(working, null, List.of(), 0, waiting, noAgent);
        }
        List<AgentView> agents = a.agents();
        return new StageActivity(working, agents == null || agents.isEmpty() ? null : agents.get(0),
                a.snapshot(ITEMS), a.lastSeq(), waiting, noAgent);
    }

    /** {@code Griller}: the newest agent's name as a heading starts with it. */
    public String agentName() {
        return agent == null ? null : capital(agent.label());
    }

    static String capital(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
