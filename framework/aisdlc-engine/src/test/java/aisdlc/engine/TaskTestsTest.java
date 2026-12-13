package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The matching rules of the task-tests check (WP41): a plan's {@code Tests} entry against the passed test IDs of a
 * precheck ({@code classname#name}, as {@code SurefireReports.testId} writes them).
 */
class TaskTestsTest {

    @Test
    void aClassEntryMatchesTheClassWithOrWithoutItsPackage() {
        assertThat(TaskTests.matches("OmsClientTest", "com.example.orders.oms.OmsClientTest#timesOut")).isTrue();
        assertThat(TaskTests.matches("OmsClientTest", "OmsClientTest#timesOut")).as("the default package").isTrue();
        assertThat(TaskTests.matches("oms.OmsClientTest", "com.example.orders.oms.OmsClientTest#timesOut")).isTrue();
        assertThat(TaskTests.matches("com.example.orders.oms.OmsClientTest", "com.example.orders.oms.OmsClientTest#x")).isTrue();
        assertThat(TaskTests.matches(" OmsClientTest ", "com.example.OmsClientTest#x")).as("spaces").isTrue();
    }

    @Test
    void aClassEntryDoesNotMatchAnotherClassWhoseNameOnlyEndsOrStartsTheSame() {
        assertThat(TaskTests.matches("OmsClientTest", "com.example.MyOmsClientTest#x")).isFalse();
        assertThat(TaskTests.matches("OmsClientTest", "com.example.OmsClientTestSupport#x")).isFalse();
        assertThat(TaskTests.matches("other.OmsClientTest", "com.example.oms.OmsClientTest#x")).isFalse();
        assertThat(TaskTests.matches("omsclienttest", "com.example.OmsClientTest#x")).as("names are case-sensitive").isFalse();
        assertThat(TaskTests.matches("OmsClient*", "com.example.OmsClientTest#x")).as("no wildcards").isFalse();
    }

    @Test
    void aClassEntryMatchesItsNestedClassesAtAnyDepth() {
        assertThat(TaskTests.matches("OmsClientTest", "com.example.OmsClientTest$Timeouts#slowAnswer")).isTrue();
        assertThat(TaskTests.matches("OmsClientTest", "com.example.OmsClientTest$Timeouts$Read#slowAnswer")).isTrue();
        assertThat(TaskTests.matches("OmsClientTest", "OmsClientTest$Timeouts#slowAnswer")).isTrue();
        assertThat(TaskTests.matches("OmsClientTest$Timeouts", "com.example.OmsClientTest$Timeouts#slowAnswer")).isTrue();
        assertThat(TaskTests.matches("OmsClientTest$Timeouts", "com.example.OmsClientTest$Timeouts$Read#x")).isTrue();
        assertThat(TaskTests.matches("OmsClientTest$Timeouts", "com.example.OmsClientTest#slowAnswer")).isFalse();
        assertThat(TaskTests.matches("OmsClientTest", "com.example.MyOmsClientTest$Timeouts#x")).isFalse();
        assertThat(TaskTests.matches("Timeouts", "com.example.OmsClientTest$Timeouts#x")).as("the nested name alone is not the class")
                .isFalse();
    }

    @Test
    void aMethodEntryMatchesThatMethodWithSurefiresSuffixes() {
        String cls = "com.example.status.StatusDerivationTest#";
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "shipped")).isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "shipped()")).isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "shipped(String)")).isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "shipped(String, int)[3]")).isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "shipped[2]")).isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped()", cls + "shipped")).as("the entry's () is ignored")
                .isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", "com.example.status.StatusDerivationTest$Late#shipped"))
                .as("a method of a nested class").isTrue();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "shippedAndDelivered")).isFalse();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", cls + "notShipped")).isFalse();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", "com.example.status.OtherTest#shipped")).isFalse();
        assertThat(TaskTests.matches("StatusDerivationTest#", cls + "shipped")).as("an empty method").isFalse();
        assertThat(TaskTests.matches("StatusDerivationTest#shipped", "shipped")).as("an ID without a class").isFalse();
    }

    @Test
    void missingKeepsThePlansOrderAndSkipsTheCheckWhenThePassedTestsAreNotReported() {
        List<String> named = List.of("OmsClientTest", "StatusDerivationTest#shipped", "SearchTest");
        assertThat(TaskTests.missing(named, List.of("com.example.SearchTest#byCustomer")))
                .containsExactly("OmsClientTest", "StatusDerivationTest#shipped");
        assertThat(TaskTests.missing(named, List.of())).containsExactlyElementsOf(named);
        assertThat(TaskTests.missing(named, List.of("com.example.oms.OmsClientTest#timesOut",
                "com.example.status.StatusDerivationTest#shipped()", "com.example.SearchTest$Paging#second"))).isEmpty();
        assertThat(TaskTests.missing(named, null)).as("the runner does not report passed tests").isEmpty();
        assertThat(TaskTests.missing(List.of(), List.of())).as("Tests: none").isEmpty();
        assertThat(TaskTests.missing(List.of(" ", "SearchTest"), List.of("SearchTest#a"))).isEmpty();
    }
}
