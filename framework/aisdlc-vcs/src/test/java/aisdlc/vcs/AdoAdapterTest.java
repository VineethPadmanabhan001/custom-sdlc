package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** DD-15 layer 1: the adapter has no way to merge, approve, complete, vote, set auto-complete or deploy. */
class AdoAdapterTest {

    private static final List<String> FORBIDDEN = List.of("merge", "approve", "complete", "vote", "autocomplete", "auto", "deploy");

    private static boolean forbidden(String methodName) {
        String n = methodName.toLowerCase();
        return FORBIDDEN.stream().anyMatch(n::startsWith);
    }

    @Test
    void theInterfaceHasExactlyThePermittedMethods() {
        Set<String> names = new TreeSet<>();
        for (Method m : AdoAdapter.class.getDeclaredMethods()) {
            names.add(m.getName());
        }
        assertThat(names).containsExactly("createPrLink", "detectMerge", "push");
    }

    @Test
    void noMethodNameOfTheInterfaceOrTheStubIsAForbiddenAction() {
        for (Class<?> c : List.of(AdoAdapter.class, AdoStub.class, GitRemote.class)) {
            for (Method m : c.getMethods()) {
                if (m.getDeclaringClass() == Object.class) {
                    continue;
                }
                assertThat(forbidden(m.getName())).as(c.getSimpleName() + "." + m.getName()).isFalse();
            }
        }
    }

    @Test
    void theCheckItselfCatchesForbiddenNames() {
        assertThat(Arrays.asList("mergePr", "approve", "completePullRequest", "vote", "autoComplete", "deployTo"))
                .allMatch(AdoAdapterTest::forbidden);
        assertThat(Arrays.asList("push", "createPrLink", "detectMerge")).noneMatch(AdoAdapterTest::forbidden);
    }
}
