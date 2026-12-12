package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.ingest.DesignModel;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DesignFieldsTest {

    @Test
    void typeTextIsReadIntoBaseTypeAndFormat() {
        assertThat(DesignFields.parseType("string")).containsExactly("string", null);
        assertThat(DesignFields.parseType("string (date-time)")).containsExactly("string", "date-time");
        assertThat(DesignFields.parseType("String(12)")).containsExactly("string", null);
        assertThat(DesignFields.parseType("number")).containsExactly("number", null);
        assertThat(DesignFields.parseType("decimal(10,2)")).containsExactly("number", null);
        assertThat(DesignFields.parseType("double")).containsExactly("number", "double");
        assertThat(DesignFields.parseType("int")).containsExactly("integer", null);
        assertThat(DesignFields.parseType("Boolean")).containsExactly("boolean", null);
        assertThat(DesignFields.parseType("enum")).containsExactly("enum", null);
        assertThat(DesignFields.parseType("date")).containsExactly("string", "date");
        assertThat(DesignFields.parseType("timestamp")).containsExactly("string", "date-time");
        assertThat(DesignFields.parseType("array")).containsExactly("array", null);
        assertThat(DesignFields.parseType("Money amount in cents!")).containsExactly(null, null);
        assertThat(DesignFields.parseType("")).containsExactly(null, null);
    }

    @Test
    void mandatoryWords() {
        assertThat(DesignFields.isMandatory("Yes")).isTrue();
        assertThat(DesignFields.isMandatory(" Mandatory ")).isTrue();
        assertThat(DesignFields.isMandatory("No")).isFalse();
        assertThat(DesignFields.isMandatory("")).isFalse();
        assertThat(DesignFields.isMandatory("Optional")).isFalse();
    }

    @Test
    void theSamplesFinalTableIsReadWithEnumValuesFromItsTables(@TempDir Path repo) throws IOException {
        TestSupport.startAndIngest(repo);
        DesignModel design = DesignModel.load(new aisdlc.core.Paths(repo).featureDir(TestSupport.FEATURE));
        DesignFields.Table t = DesignFields.read(design).orElseThrow();
        assertThat(t.chunk()).isEqualTo("final-api-mapping");
        assertThat(t.endpoint()).isEqualTo("/v1/orders/{orderId}/status");
        assertThat(t.fields()).hasSize(11);
        DesignFields.Field status = t.fields().get(2);
        assertThat(status.path()).isEqualTo("status");
        assertThat(status.baseType()).isEqualTo("enum");
        assertThat(status.mandatory()).isTrue();
        assertThat(status.enumValues()).containsExactly("RECEIVED", "PROCESSING", "SHIPPED", "DELIVERED", "CANCELLED");
        DesignFields.Field pay = t.fields().get(8);
        assertThat(pay.path()).isEqualTo("payment.status");
        assertThat(pay.enumValues()).containsExactly("AUTHORISED", "CAPTURED", "REFUNDED", "FAILED");
        DesignFields.Field created = t.fields().get(3);
        assertThat(created.baseType()).isEqualTo("string");
        assertThat(created.format()).isEqualTo("date-time");
        assertThat(t.fields().get(5).mandatory()).isFalse();
    }
}
