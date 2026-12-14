package com.precare.triage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The fixture {@code python-parity.json} was produced by running the ORIGINAL Python
 * {@code services/ai_service.py} on synthetic reports. Every field must match exactly, so the
 * new backend triages reports exactly like the old one.
 */
class TriageParityTest {

    /** The Python code substitutes this hard-coded name when no patient name is found. */
    private static final String PYTHON_PLACEHOLDER_NAME = "Ananya R";
    /** The Python code reports age 26 when the report states none; the Java port reports null. */
    private static final int PYTHON_DEFAULT_AGE = 26;

    private final TriageEngine engine = new TriageEngine();

    static Stream<Map<String, Object>> cases() throws Exception {
        try (InputStream in = TriageParityTest.class.getResourceAsStream("/triage/python-parity.json")) {
            List<Map<String, Object>> list = JsonMapper.builder().build()
                    .readValue(in, new TypeReference<List<Map<String, Object>>>() {
                    });
            return list.stream();
        }
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("cases")
    void matchesPythonImplementation(Map<String, Object> expected) {
        String text = (String) expected.get("text");
        String file = (String) expected.get("file");

        TriageEngine.Assessment a = engine.analyze(text, file, PYTHON_PLACEHOLDER_NAME);

        assertThat(engine.isPregnancyMedicalReport(text, file)).as("is_pregnancy_report")
                .isEqualTo(expected.get("is_pregnancy_report"));
        assertThat(a.risk().name()).as("risk").isEqualTo(expected.get("risk"));
        assertThat(a.score()).as("score").isEqualTo(((Number) expected.get("score")).doubleValue());
        assertThat(a.patientName()).as("patient_name").isEqualTo(expected.get("patient_name"));
        assertThat(a.age() == null ? PYTHON_DEFAULT_AGE : a.age()).as("age")
                .isEqualTo(((Number) expected.get("age")).intValue());
        assertThat(a.indicatorMaps()).as("indicators").isEqualTo(expected.get("indicators"));
        assertThat(a.reason()).as("reason").isEqualTo(expected.get("reason"));
        assertThat(a.recommendation()).as("recommendation").isEqualTo(expected.get("recommendation"));
        assertThat(a.keySignals()).as("key_signals").isEqualTo(expected.get("key_signals"));
    }

    @Test
    void formatsNumbersLikePython() {
        assertThat(TriageEngine.py(11.0)).isEqualTo("11.0");
        assertThat(TriageEngine.py(10.4)).isEqualTo("10.4");
        assertThat(TriageEngine.g(95.0)).isEqualTo("95");
        assertThat(TriageEngine.g(126.5)).isEqualTo("126.5");
    }
}
