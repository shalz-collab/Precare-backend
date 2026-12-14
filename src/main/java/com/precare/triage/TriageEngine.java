package com.precare.triage;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Deterministic maternal-health triage: extracts vitals and lab values from report text and
 * classifies risk as FINE / MODERATE / DANGER.
 *
 * <p>This is a line-by-line port of {@code services/ai_service.py} from the original Python
 * backend. Patterns and thresholds are intentionally identical so both backends classify a
 * report the same way; {@code TriageParityTest} checks that against outputs from the Python code.
 * Clinical thresholds must be reviewed by a clinician before any change.
 */
@Component
public class TriageEngine {

    public enum Risk { FINE, MODERATE, DANGER }

    /** One extracted biomarker. Serialised with snake_case keys for the API and storage. */
    public record Indicator(String name, String value, String normalRange, String status, String description) {
        public boolean abnormal() {
            return "abnormal".equals(status);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("value", value);
            m.put("normal_range", normalRange);
            m.put("status", status);
            m.put("description", description);
            return m;
        }
    }

    public record Assessment(Risk risk, double score, String patientName, Integer age, List<Indicator> indicators,
                             String reason, String recommendation, List<String> keySignals) {
        public List<Map<String, Object>> indicatorMaps() {
            return indicators.stream().map(Indicator::toMap).toList();
        }
    }

    private static final int I = Pattern.CASE_INSENSITIVE;

    // ---- shared patterns (module-level regexes in the Python original)
    static final Pattern STRICT_PREGNANCY = Pattern.compile(
            "\\b(pregnan\\w*|prenatal|antenatal|maternal|obstetric\\w*|gynecol\\w*|gestat\\w*|trimester\\w*|fetal|foetal|fhr|preeclampsia|eclampsia|gravida|primigravida|multigravida|\\bpara\\b|lmp|edd|beta[- ]?hcg|fundal\\s*height|amniotic\\s*fluid|crown[- ]?rump|bpd|crl|efw|placenta|anc\\s*card|anc\\s*profile|anc\\s*visit|maternity|prenatal\\s*care|maternal\\s*serum|quadruple\\s*marker|double\\s*marker|nuchal\\s*translucency|nt\\s*scan|anomaly\\s*scan|usg\\s*obstetric|usg\\s*pelvis|fundus)\\b", I);
    static final Pattern DISALLOWED_DOC = Pattern.compile(
            "\\b(invoice|receipt|resume|curriculum\\s*vitae|cv|passport|driver\\s*license|driving\\s*license|vehicle|insurance\\s*policy|tax\\s*return|salary\\s*slip|payslip|utility\\s*bill|bank\\s*statement|rental\\s*agreement|employment\\s*contract|homework|assignment|source\\s*code|github|movie\\s*ticket|flight\\s*ticket|boarding\\s*pass|electricity\\s*bill|certificate\\s*of\\s*completion)\\b", I);
    static final Pattern HB = Pattern.compile(
            "\\b(?:hemoglobin|haemoglobin|hb)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{1,2}(?:\\.\\d{1,2})?)\\s*(?:g/dl|gm/dl|g%|gm%|g/l)?\\b", I);
    static final Pattern BP = Pattern.compile(
            "\\b(?:blood\\s*pressure|b\\.?p\\.?)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{2,3}\\s*/\\s*\\d{2,3})\\s*(?:mm\\s*hg|mmhg)?\\b", I);
    static final Pattern GLUCOSE = Pattern.compile(
            "\\b(?:fasting\\s*blood\\s*sugar|fbs|random\\s*blood\\s*sugar|rbs|blood\\s*glucose|fasting\\s*glucose|ogtt|gct|postprandial\\s*glucose|ppbs)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{2,3}(?:\\.\\d{1,2})?)\\s*(?:mg/dl|mmol/l)?\\b", I);
    static final Pattern HCG = Pattern.compile(
            "\\b(?:beta[- ]?hcg|b[- ]?hcg|total\\s*hcg|human\\s*chorionic\\s*gonadotropin)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*([\\d.,]+)\\s*(?:miu/ml|iu/l|ng/ml)?\\b", I);
    static final Pattern TSH = Pattern.compile(
            "\\b(?:tsh|thyroid\\s*stimulating\\s*hormone)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{1,2}(?:\\.\\d{1,2})?)\\s*(?:u[iu]/ml|miu/l|ng/dl)?\\b", I);
    static final Pattern PLATELET = Pattern.compile(
            "\\b(?:platelet\\s*count|total\\s*platelet|platelets)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*([\\d.,]+)\\s*(?:lakhs?/cumm|lakhs?/mcl|/cumm|/mcl|/ul|x10\\^3/ul|x10\\^5/ul|k/ul)?\\b", I);
    static final Pattern GESTATIONAL_AGE = Pattern.compile(
            "\\b(?:gestational\\s*age|ga|period\\s*of\\s*gestation|pog|gestation)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{1,2}(?:\\s*(?:weeks?|wks?)(?:\\s*(?:\\+|and)?\\s*\\d\\s*(?:days?|d))?))\\b", I);
    static final Pattern EDD = Pattern.compile(
            "\\b(?:edd|expected\\s*date\\s*of\\s*delivery|expected\\s*delivery\\s*date)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{1,2}[-/\\.]\\d{1,2}[-/\\.]\\d{2,4}|\\d{1,2}\\s*[-/]?\\s*[A-Za-z]{3,9}\\s*[-/]?\\s*\\d{2,4})\\b", I);
    static final Pattern FHR = Pattern.compile(
            "\\b(?:fetal\\s*heart\\s*rate|fhr|fetal\\s*cardiac\\s*activity|fetal\\s*heart)(?:\\s*\\([^)]*\\))?\\s*[:=–-]?\\s*(\\d{2,3})\\s*(?:bpm|beats/min)?\\b", I);

    // ---- indicator-specific patterns
    private static final Pattern BP_VALUE = Pattern.compile(
            "(?<![<>≤≥])\\b([89]\\d|1\\d\\d|2\\d\\d)\\s*/\\s*([4-9]\\d|1[0-4]\\d)\\s*(?:mm\\s*hg|mmhg)?\\b", I);
    private static final Pattern BP_PARTS = Pattern.compile("(\\d{2,3})\\s*/\\s*(\\d{2,3})");
    private static final Pattern PULSE = Pattern.compile(
            "\\b(?:pulse(?:\\s*rate)?|maternal\\s*pulse|pr)\\s*[:=–-]?\\s*(\\d{2,3})\\s*(?:bpm|beats/min)?\\b", I);
    private static final Pattern RR = Pattern.compile("\\b(?:respiratory(?:\\s*rate)?|rr)\\s*[:=–-]?\\s*(\\d{1,2})\\b", I);
    private static final Pattern RR_ALT = Pattern.compile("\\b(\\d{1,2})\\s*(?:/min|breaths/min)\\b", I);
    private static final Pattern SPO2 = Pattern.compile(
            "\\b(?:spo2|spoz|oxygen\\s*sat(?:uration)?)\\s*[:=–-]?\\s*([89]\\d|100)\\s*%", I);
    private static final Pattern SPO2_ALT = Pattern.compile("\\b([89]\\d|100)\\s*%");
    private static final Pattern TEMP = Pattern.compile(
            "\\b(?:temp(?:erature)?)\\s*[:=–-]?\\s*(\\d{2,3}(?:\\.\\d)?)\\s*(?:°?C|°?F|'F)\\b", I);
    private static final Pattern TEMP_ALT = Pattern.compile("\\b(\\d{2,3}(?:\\.\\d)?)\\s*(?:°?C|°?F|'F)\\b");
    private static final Pattern HB_VALUE = Pattern.compile(
            "(?<![-–\\d])\\b(\\d{1,2}(?:\\.\\d{1,2})?)\\s*(?:g/dl|gm/dl|g%|gm%|g/l)\\b", I);
    private static final Pattern FBS = Pattern.compile(
            "\\b(?:blood\\s*sugar\\s*\\(fasting\\)|fasting\\s*blood\\s*sugar|fbs)\\s*[:=–-]?\\s*(\\d{2,3}(?:\\.\\d{1,2})?)\\s*(?:mg/dl)?\\b", I);
    private static final Pattern PPBS = Pattern.compile(
            "\\b(?:blood\\s*sugar\\s*\\(pp\\)|postprandial\\s*blood\\s*sugar|ppbs)\\s*[:=–-]?\\s*(\\d{2,3}(?:\\.\\d{1,2})?)\\s*(?:mg/dl)?\\b", I);
    private static final Pattern GLUCOSE_VALUE = Pattern.compile(
            "(?<![<>≤≥\\d])\\b(\\d{2,3}(?:\\.\\d{1,2})?)\\s*(?:mg/dl|mmol/l)\\b", I);
    private static final Pattern URINE_NORMAL = Pattern.compile(
            "\\b(?:urine(?:\\s*analysis)?|urine\\s*protein|urine\\s*albumin|albumin)\\s*[:=–-]?\\s*(?:normal|nil|neg|negative|absent|clear)\\b", I);
    private static final Pattern PROTEIN = Pattern.compile(
            "\\b(?:urine\\s*protein|urine\\s*albumin|protein|albumin)\\b[^\\n\\r]*?[:=–-]?\\s*(\\+{1,4}|\\*{1,4}|\\+[1-4]|moderate|severe|trace|nil|neg|negative|normal)\\b", I);
    private static final Pattern PROTEIN_MULTILINE = Pattern.compile(
            "\\b(?:urine\\s*protein|urine\\s*albumin|protein|albumin)\\b.*?(?:\\n.*?){0,10}?(\\+{1,4}|\\*{1,4}|\\+[1-4]|moderate|severe|trace|nil|neg|negative|normal)", I);
    private static final Pattern PROTEIN_NORMAL_VALUE = Pattern.compile("^(nil|neg|negative|absent|normal)$", I);
    private static final Pattern MODERATE_REPEAT = Pattern.compile("(\\(Moderate\\)\\s*)+");
    private static final Pattern TSH_VALUE = Pattern.compile(
            "\\b(?:tsh|thyroid(?:\\s*stimulating\\s*hormone)?)\\s*(?:\\(thyroid\\))?\\s*[:=–-]?\\s*(\\d{1,2}(?:\\.\\d{1,2})?)\\s*(?:u[iu]/ml|miu/l|ng/dl)?\\b", I);
    private static final Pattern GA_ALT = Pattern.compile(
            "\\b(\\d{1,2}\\s*(?:Weeks?|Wks?)(?:\\s*(?:\\+|and|\\()?[\\d\\s\\w\\)]*)?)\\b", I);
    private static final Pattern FHR_VALUE = Pattern.compile(
            "\\b(?:fetal\\s*heart(?:\\s*rate)?|fhr|fetal\\s*cardiac)\\s*[:=–-]?\\s*(\\d{2,3})\\s*(?:bpm|beats/min)?\\b", I);
    private static final Pattern PLATELET_VALUE = Pattern.compile(
            "\\b(?:platelet\\s*count|total\\s*platelet|platelets)\\b.*?(?:\\n.*?){0,5}?([\\d.,]+)\\s*(?:lakhs?/µl|lakhs?/ul|/hl|/ul|/µl|/cumm|/mcl|k/ul)?\\b", I);
    private static final Pattern PLATELET_COMMA = Pattern.compile(
            "(?<![-–])\\b(\\d{2,3}(?:,\\d{3})+)\\s*(?:/hl|/ul|/µl|/cumm|/mcl|k/ul)?\\b", I);
    private static final Pattern WEIGHT = Pattern.compile("\\b(?:weight|wt)?\\s*[:=–-]?\\s*(\\d{1,3}(?:\\.\\d)?)\\s*kg\\b", I);
    private static final Pattern WEEKS_ANY = Pattern.compile("\\b\\d{1,2}\\s*weeks?\\b");
    private static final Pattern PREGNANCY_TERMS_EXTRA = Pattern.compile(
            "\\b(antenatal|obstetric|gravida|para|g\\d\\s*p\\d|fetal|preeclampsia)\\b");
    private static final Pattern EXPLICIT_HIGH_RISK = Pattern.compile(
            "\\b(high risk|danger|critical|emergency alert:\\s*yes|preeclampsia|severe anemia|gestational diabetes)\\b");
    private static final Pattern NON_ASCII = Pattern.compile("[^\\x20-\\x7E\\n\\r\\t]");

    // ---- name / age patterns
    private static final Pattern NAME_PREFIX = Pattern.compile(
            "^(?:Mrs\\.?|Ms\\.?|Miss|Dr\\.?|Patient(?:\\s*Name)?\\s*[:=–-]?|Name\\s*[:=–-]?)\\s*", I);
    private static final Pattern PARENS = Pattern.compile("\\([^)]*\\)");
    private static final Pattern NAME_NOISE_SUFFIX = Pattern.compile(
            "(?:[\\s,:\\-_/\\\\|]+|(?<=[a-zA-Z]))(?:Patient|Pt|Age|Yrs|Years|Sex|Gender|Female|Male|Date|Ref|Doctor|Dr|Hospital|Clinic|Center|Centre|Report|Client|W/o|D/o|S/o|C/o|Reg|IPD|OPD|UHID|MRN|ID|No|Num|Number|Phone|Mobile|Contact|Address|Lab|Specimen|Sample|Referred|Bed|Ward|Room|Gestational|Antenatal|Prenatal|Maternal|Obstetric|Vitals).*$", I);
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[\\s.,:\\-_]+$");
    private static final Pattern PLACEHOLDER_NAME = Pattern.compile(
            "^(test|test\\s*patient|synthetic|sample|dummy|demo|null|undefined|patient|gestational|antenatal|prenatal|maternal)$", I);
    private static final Pattern NON_PERSON = Pattern.compile(
            "\\b(hospital|clinic|diagnostic|center|centre|speciality|specialty|healthcare|health|nursing|maternity|pathology|radiology|laboratory|lab|college|institute|foundation|trust|sunrise|apollo|manipal|fortis|max|aiims|department|consultant|unit|division|medical\\s*record|prescription|invoice|receipt|gestational|antenatal|prenatal|maternal|obstetric|obstetrics|gynaecology|gynecology|ultrasound|sonography|sonogram|check-up|checkup|investigation|findings|vital|vitals|parameters|observation|observations|assessment|doctor|visit|date|report|information|registration|profile)\\b", I);
    private static final List<Pattern> NAME_PATTERNS = List.of(
            Pattern.compile("\\b(?:Patient\\s*Name|Pt\\.?\\s*Name|Name\\s*of\\s*(?:the\\s*)?Patient|Mother(?:'s)?\\s*Name|Expectant\\s*Mother|Client\\s*Name)\\s*[:=–-]?\\s*(?:Mrs\\.?|Ms\\.?|Miss|Dr\\.?)?\\s*([A-Za-z][A-Za-z\\s.']{1,50})", I),
            Pattern.compile("(?:Patient\\s*Name|Pt\\.?\\s*Name)[\\s\\n]+(?:Gestational\\s*Age[\\s\\n]+)?(?:Doctor[\\s\\n]+)?(?:Mrs\\.?|Ms\\.?|Miss)?\\s*([A-Z][a-z]+(?:\\s+[A-Z][a-z]+)+)", I),
            Pattern.compile("(?:Patient\\s*Name|Pt\\.?\\s*Name)\\s*\\n\\s*([A-Za-z][A-Za-z\\s.']{2,40})", I),
            Pattern.compile("\\b(?:Mrs\\.?|Ms\\.?|Miss)\\s+([A-Za-z][A-Za-z\\s.']{1,45})", I),
            Pattern.compile("\\bPatient\\s*[:=–-]\\s*([A-Za-z][A-Za-z\\s.']{1,45})", I),
            Pattern.compile("\\bName\\s*[:=–-]\\s*([A-Za-z][A-Za-z\\s.']{1,45})", I));
    private static final Pattern FILENAME_NOISE = Pattern.compile(
            "\\b(report|img|image|scan|photo|file|doc|pregnancy|medical|lab|antenatal|prenatal|results?|new|final|\\(\\d+\\))\\b", I);
    private static final Pattern HEXISH = Pattern.compile("^[0-9a-fA-F\\s]{8,}$");
    private static final Pattern FOUR_DIGITS = Pattern.compile("\\d{4,}");
    private static final List<Pattern> AGE_PATTERNS = List.of(
            Pattern.compile("\\bAge\\s*[:=–-]?\\s*(\\d{2})\\s*(?:years?|yrs?|y\\b)?(?!\\s*(?:weeks?|wks?|days?|months?))", I),
            Pattern.compile("\\b(\\d{2})\\s*(?:years?|yrs?|y\\s*old)\\b(?!\\s*(?:of\\s*gestation|gestation|pregnancy))", I),
            Pattern.compile("\\bAge\\s*(?:\\/|\\s*and\\s*|\\s*&\\s*)\\s*(?:Sex|Gender)\\s*[:=–-]?\\s*(\\d{2})\\b", I),
            Pattern.compile("\\b(?:Patient\\s*Age|Mother(?:'s)?\\s*Age|Pt\\.?\\s*Age)\\s*[:=–-]?\\s*(\\d{2})\\b", I),
            Pattern.compile("\\bAge\\s*[:=–-]?\\s*(\\d{2})\\b(?!\\s*(?:weeks?|wks?|days?|months?))", I));

    // =====================================================================================

    /** Returns the extracted patient name, or {@code "Patient"} when none could be found. */
    public String extractPatientName(String text, String filename) {
        String fromText = extractNameFromText(text);
        return fromText != null ? fromText : nameFromFilename(filename);
    }

    /** The patient name stated in the report text, or {@code null} if it states none. */
    String extractNameFromText(String text) {
        String clean = NON_ASCII.matcher(text).replaceAll(" ");
        for (Pattern p : NAME_PATTERNS) {
            Matcher m = p.matcher(clean);
            if (m.find() && m.group(1) != null && !m.group(1).isEmpty()) {
                String cand = cleanPatientName(m.group(1));
                if (!"Patient".equals(cand)) {
                    return cand;
                }
            }
        }
        return null;
    }

    /** Best-effort guess from a file name such as {@code Lakshmi_Devi_report.pdf}; {@code "Patient"} if none. */
    String nameFromFilename(String filename) {
        if (filename != null && !filename.isEmpty()) {
            String stem = stem(filename).replace("_", " ").replace("-", " ");
            stem = FILENAME_NOISE.matcher(stem).replaceAll("").strip();
            if (!HEXISH.matcher(stem).find() && !FOUR_DIGITS.matcher(stem).find() && stem.length() >= 3) {
                StringBuilder sb = new StringBuilder();
                for (String w : stem.trim().split("\\s+")) {
                    if (w.isEmpty()) {
                        continue;
                    }
                    if (!sb.isEmpty()) {
                        sb.append(' ');
                    }
                    sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase(Locale.ROOT));
                }
                String name = sb.toString();
                String lower = name.toLowerCase(Locale.ROOT);
                if (!List.of("patient", "doc", "image", "sample", "test", "test patient").contains(lower)) {
                    return name;
                }
            }
        }
        return "Patient";
    }

    private static boolean isPlaceholderName(String name) {
        return List.of("test", "patient", "user", "test patient", "sample", "dummy", "demo", "null")
                .contains(name.toLowerCase(Locale.ROOT));
    }

    static String cleanPatientName(String name) {
        if (name == null || name.isEmpty()) {
            return "Patient";
        }
        String cleaned = name.split("\n", -1)[0].split("\r", -1)[0].strip();
        cleaned = NAME_PREFIX.matcher(cleaned).replaceAll("");
        cleaned = PARENS.matcher(cleaned).replaceAll("").strip();
        cleaned = NAME_NOISE_SUFFIX.matcher(cleaned).replaceAll("");
        cleaned = TRAILING_PUNCT.matcher(cleaned).replaceAll("").strip();
        if (PLACEHOLDER_NAME.matcher(cleaned).find()) {
            return "Patient";
        }
        if (cleaned.isEmpty() || cleaned.length() < 2 || NON_PERSON.matcher(cleaned).find()) {
            return "Patient";
        }
        return cleaned;
    }

    /** Mother's age in years (15-55) if the report states it. */
    public OptionalInt extractMotherAge(String text) {
        String clean = NON_ASCII.matcher(text).replaceAll(" ");
        for (Pattern p : AGE_PATTERNS) {
            Matcher m = p.matcher(clean);
            while (m.find()) {
                if (m.group(1) != null) {
                    int v = Integer.parseInt(m.group(1));
                    if (v >= 15 && v <= 55) {
                        return OptionalInt.of(v);
                    }
                }
            }
        }
        return OptionalInt.empty();
    }

    public List<Indicator> extractIndicators(String text) {
        List<Indicator> out = new ArrayList<>();
        String clean = NON_ASCII.matcher(text).replaceAll(" ");

        // 1. Blood pressure (skip reference ranges like "<140/90")
        Matcher bp = firstMatch(clean, BP_VALUE, BP);
        if (bp != null) {
            Matcher parts = BP_PARTS.matcher(bp.group(0).strip());
            if (parts.find()) {
                int sys = Integer.parseInt(parts.group(1));
                int dia = Integer.parseInt(parts.group(2));
                boolean abnormal = sys >= 130 || dia >= 85 || sys < 90;
                out.add(ind("Blood Pressure", sys + "/" + dia + " mmHg", "90/60 - 120/80 mmHg", abnormal,
                        "Maternal blood pressure to screen for gestational hypertension and preeclampsia."));
            }
        }

        // 2. Maternal pulse
        Matcher pulse = firstMatch(clean, PULSE);
        if (pulse != null) {
            int v = Integer.parseInt(pulse.group(1));
            out.add(ind("Maternal Pulse Rate", v + " bpm", "60 - 99 bpm", v < 60 || v >= 100,
                    "Maternal cardiac frequency monitoring."));
        }

        // 3. Respiratory rate
        Matcher rr = firstMatch(clean, RR, RR_ALT);
        if (rr != null) {
            int v = Integer.parseInt(rr.group(1));
            out.add(ind("Respiratory Rate", v + " /min", "12 - 20 /min", v < 12 || v > 20,
                    "Maternal respiratory ventilation rate."));
        }

        // 4. SpO2
        Matcher spo2 = firstMatch(clean, SPO2, SPO2_ALT);
        if (spo2 != null) {
            int v = Integer.parseInt(spo2.group(1));
            out.add(ind("Oxygen Saturation (SpO₂)", v + " %", "95 - 100 %", v < 95,
                    "Peripheral arterial blood oxygen saturation."));
        }

        // 5. Temperature (Fahrenheit if > 60)
        Matcher temp = firstMatch(clean, TEMP, TEMP_ALT);
        if (temp != null) {
            double t = Double.parseDouble(temp.group(1));
            boolean abnormal;
            String display;
            if (t > 60.0) {
                abnormal = t >= 100.4 || t < 97.0;
                display = String.format(Locale.ROOT, "%.1f °F", t);
            } else {
                abnormal = t >= 38.0 || t < 36.0;
                display = String.format(Locale.ROOT, "%.1f °C", t);
            }
            out.add(ind("Body Temperature", display, "97.0 - 99.0 °F (36.5 - 37.5 °C)", abnormal,
                    "Maternal thermoregulation and maternal fever screening."));
        }

        // 6. Hemoglobin (skip reference ranges like "11-15")
        Matcher hb = firstMatch(clean, HB_VALUE, HB);
        if (hb != null) {
            double v = Double.parseDouble(hb.group(1));
            if (v >= 4.0 && v <= 20.0) {
                out.add(ind("Hemoglobin (Hb)", py(v) + " g/dL", "11.0 - 14.0 g/dL", v < 11.0 || v > 15.0,
                        "Critical prenatal biomarker for detecting maternal anemia and ensuring adequate fetal oxygenation."));
            }
        }

        // 7. Blood glucose: fasting, post-prandial, or general
        Matcher fbs = firstMatch(clean, FBS);
        Matcher ppbs = firstMatch(clean, PPBS);
        if (fbs != null) {
            double v = Double.parseDouble(fbs.group(1));
            out.add(ind("Fasting Blood Sugar", g(v) + " mg/dL", "70 - 95 mg/dL", v >= 95 || v < 70,
                    "Fasting plasma glucose screening for gestational diabetes mellitus (GDM)."));
        }
        if (ppbs != null) {
            double v = Double.parseDouble(ppbs.group(1));
            out.add(ind("Postprandial Blood Sugar (PP)", g(v) + " mg/dL", "< 120 mg/dL", v >= 120,
                    "Postprandial glycemic load evaluation for gestational diabetes management."));
        }
        if (fbs == null && ppbs == null) {
            Matcher glu = firstMatch(clean, GLUCOSE_VALUE, GLUCOSE);
            if (glu != null) {
                double v = Double.parseDouble(glu.group(1));
                if (v >= 40.0 && v <= 400.0) {
                    out.add(ind("Blood Glucose (FBS / RBS)", g(v) + " mg/dL", "70 - 99 mg/dL", v >= 100 || v < 70,
                            "Screens for gestational diabetes mellitus (GDM) during pregnancy."));
                }
            }
        }

        // 8. Urine protein / albumin
        if (URINE_NORMAL.matcher(clean).find()) {
            out.add(new Indicator("Urine Protein / Albumin", "Nil / Normal", "Nil / Negative", "normal",
                    "Primary diagnostic marker for preeclampsia and renal workload."));
        } else {
            Matcher prot = firstMatch(clean, PROTEIN, PROTEIN_MULTILINE);
            if (prot != null) {
                String raw = prot.group(1).strip();
                String v = raw.replace("**", "++ (Moderate)").replace("++", "++ (Moderate)")
                        .replace("***", "+++ (High)").replace("+2", "++ (Moderate)");
                v = MODERATE_REPEAT.matcher(v).replaceAll("(Moderate)").strip();
                String lower = v.toLowerCase(Locale.ROOT);
                if (lower.equals("moderate")) {
                    v = "++ (Moderate)";
                } else if (lower.equals("severe")) {
                    v = "+++ (Severe)";
                } else if (lower.equals("trace") || lower.equals("+")) {
                    v = "+ (Trace)";
                }
                boolean abnormal = !PROTEIN_NORMAL_VALUE.matcher(v).find();
                out.add(ind("Urine Protein / Albumin", v, "Nil / Negative", abnormal,
                        "Primary diagnostic marker for preeclampsia and renal workload."));
            }
        }

        // 9. TSH
        Matcher tsh = firstMatch(clean, TSH_VALUE, TSH);
        if (tsh != null) {
            double v = Double.parseDouble(tsh.group(1));
            out.add(ind("TSH (Thyroid)", py(v) + " mIU/L", "0.5 - 2.5 mIU/L (Trimester Target)", v < 0.5 || v > 2.5,
                    "Maternal thyroid function and endocrine balance monitoring."));
        }

        // 10. Gestational age
        Matcher ga = firstMatch(clean, GESTATIONAL_AGE, GA_ALT);
        if (ga != null) {
            out.add(new Indicator("Gestational Age (POG)", ga.group(1).strip(), "37 - 42 Weeks (Term)", "normal",
                    "Current gestational duration calculated from LMP or ultrasound biometry."));
        }

        // 11. Fetal heart rate
        Matcher fhr = firstMatch(clean, FHR_VALUE, FHR);
        if (fhr != null) {
            int v = Integer.parseInt(fhr.group(1));
            if (v >= 80 && v <= 220) {
                out.add(ind("Fetal Heart Rate (FHR)", v + " bpm", "110 - 160 bpm", v < 110 || v > 160,
                        "Continuous ultrasound fetal cardiac frequency monitoring."));
            }
        }

        // 12. Platelet count
        Matcher plt = firstMatch(clean, PLATELET_VALUE, PLATELET_COMMA, PLATELET);
        if (plt != null) {
            String raw = plt.group(1).replace(",", "").strip();
            String display;
            boolean abnormal;
            try {
                double num = Double.parseDouble(raw);
                if (num > 500) {
                    display = String.format(Locale.US, "%,.0f /µL", num);
                    abnormal = num < 150000 || num > 450000;
                } else {
                    display = py(num) + " Lakhs/µL";
                    abnormal = num < 1.5 || num > 4.5;
                }
            } catch (NumberFormatException e) {
                display = raw;
                abnormal = false;
            }
            out.add(ind("Platelet Count", display, "1.5 - 4.5 Lakhs/µL", abnormal,
                    "Coagulation metric to assess risk of prenatal thrombocytopenia and bleeding."));
        }

        // 13. Maternal weight
        Matcher wt = firstMatch(clean, WEIGHT);
        if (wt != null) {
            out.add(new Indicator("Maternal Weight", wt.group(1) + " kg", "Monitored per trimester gain", "normal",
                    "Maternal body mass index monitoring."));
        }

        // 14. Expected delivery date
        Matcher edd = firstMatch(clean, EDD);
        if (edd != null) {
            out.add(new Indicator("Expected Delivery Date (EDD)", edd.group(1).strip(), "Calculated by Naegele's rule",
                    "normal", "Estimated clinical delivery milestone based on ultrasound parameters."));
        }
        return out;
    }

    /** Rejects documents that are not pregnancy / maternal-health reports. */
    public boolean isPregnancyMedicalReport(String extractedText, String filename) {
        String text = extractedText.toLowerCase(Locale.ROOT).strip();
        String fname = filename == null ? "" : filename.toLowerCase(Locale.ROOT).strip();

        if (DISALLOWED_DOC.matcher(fname).find() || DISALLOWED_DOC.matcher(text).find()) {
            return false;
        }
        if (text.length() < 15) {
            return false;
        }
        boolean term = STRICT_PREGNANCY.matcher(text).find() || STRICT_PREGNANCY.matcher(fname).find()
                || PREGNANCY_TERMS_EXTRA.matcher(text).find();
        boolean marker = GESTATIONAL_AGE.matcher(extractedText).find() || EDD.matcher(extractedText).find()
                || FHR.matcher(extractedText).find() || HCG.matcher(extractedText).find()
                || WEEKS_ANY.matcher(text).find();
        return (term || marker) && !extractIndicators(extractedText).isEmpty();
    }

    /**
     * Classifies a report.
     *
     * @param fallbackName name to use when the report does not state the patient's name
     */
    public Assessment analyze(String extractedText, String filename, String fallbackName) {
        // A name stated in the report wins. Otherwise use the account holder's name: guessing from the
        // file name turns "warning_report.pdf" or "labs.pdf" into a patient called "Warning" or "Labs".
        // (The original Python guessed from the file name first; this is a deliberate fix.)
        String raw = extractNameFromText(extractedText);
        if (raw == null || isPlaceholderName(raw)) {
            raw = fallbackName != null && !fallbackName.isBlank() ? fallbackName : nameFromFilename(filename);
        }
        String patientName = isPlaceholderName(raw) && fallbackName != null ? fallbackName : raw;

        OptionalInt ageOpt = extractMotherAge(extractedText);
        Integer age = ageOpt.isPresent() ? ageOpt.getAsInt() : null;
        List<Indicator> indicators = extractIndicators(extractedText);
        String textLower = NON_ASCII.matcher(extractedText).replaceAll(" ").toLowerCase(Locale.ROOT);
        boolean highRiskFlag = EXPLICIT_HIGH_RISK.matcher(textLower).find();

        Integer systolic = null;
        Integer diastolic = null;
        Indicator bpInd = find(indicators, "Blood Pressure", true);
        if (bpInd != null) {
            Matcher m = Pattern.compile("(\\d{2,3})\\s*/\\s*(\\d{2,3})").matcher(bpInd.value());
            if (m.find()) {
                systolic = Integer.parseInt(m.group(1));
                diastolic = Integer.parseInt(m.group(2));
            }
        }
        Integer pulse = intFrom(find(indicators, "Maternal Pulse Rate", true), "(\\d{2,3})");
        Integer rr = intFrom(find(indicators, "Respiratory Rate", true), "(\\d{1,2})");
        Integer spo2 = intFrom(find(indicators, "Oxygen Saturation", false), "(\\d{2,3})");
        Double hb = doubleFrom(find(indicators, "Hemoglobin", false), "(\\d{1,2}(?:\\.\\d{1,2})?)");
        Double glucose = doubleFrom(find(indicators, "Blood Glucose", false), "(\\d{2,3}(?:\\.\\d{1,2})?)");
        boolean proteinAbnormal = indicators.stream().anyMatch(i -> i.abnormal() && i.name().contains("Protein"));
        Integer fhr = intFrom(find(indicators, "Fetal Heart Rate", false), "(\\d{2,3})");

        List<String> signals = new ArrayList<>();
        if (systolic != null && diastolic != null) {
            signals.add("bp:" + systolic + "/" + diastolic);
        }
        if (pulse != null) {
            signals.add("pulse:" + pulse + "bpm");
        }
        if (rr != null) {
            signals.add("rr:" + rr + "/min");
        }
        if (spo2 != null) {
            signals.add("spo2:" + spo2 + "%");
        }
        if (hb != null) {
            signals.add("hb:" + py(hb));
        }
        if (glucose != null) {
            signals.add("glucose:" + py(glucose));
        }
        if (proteinAbnormal) {
            signals.add("proteinuria:positive");
        }
        if (highRiskFlag) {
            signals.add("high_risk_flag");
        }
        if (age != null && age >= 35) {
            signals.add("advanced_maternal_age:" + age);
        }

        boolean danger = highRiskFlag
                || (systolic != null && systolic >= 145)
                || (diastolic != null && diastolic >= 95)
                || (systolic != null && diastolic != null && systolic >= 135 && proteinAbnormal)
                || (pulse != null && (pulse >= 115 || pulse < 50))
                || (spo2 != null && spo2 < 95)
                || (rr != null && (rr >= 24 || rr < 10))
                || (hb != null && hb < 8.5)
                || (glucose != null && glucose >= 140)
                || (fhr != null && (fhr < 100 || fhr > 170));

        boolean moderate = (systolic != null && systolic >= 130)
                || (diastolic != null && diastolic >= 85)
                || (pulse != null && pulse >= 100)
                || (rr != null && rr >= 21)
                || (hb != null && hb < 11.0)
                || (glucose != null && glucose >= 100)
                || proteinAbnormal
                || (age != null && age >= 35)
                || (fhr != null && (fhr < 110 || fhr > 160));

        if (danger) {
            List<String> reasons = new ArrayList<>();
            if (truthy(systolic) && truthy(diastolic) && (systolic >= 145 || diastolic >= 95)) {
                reasons.add("Severe Hypertension (" + systolic + "/" + diastolic + " mmHg)");
            } else if (truthy(systolic) && truthy(diastolic)) {
                reasons.add("Blood Pressure (" + systolic + "/" + diastolic + " mmHg)");
            }
            if (truthy(pulse) && (pulse >= 115 || pulse < 50)) {
                reasons.add("Abnormal Pulse Rate (" + pulse + " bpm)");
            }
            if (truthy(spo2) && spo2 < 95) {
                reasons.add("Low Oxygen Saturation (" + spo2 + "%)");
            }
            if (truthy(hb) && hb < 8.5) {
                reasons.add("Severe Anemia (Hb " + py(hb) + " g/dL)");
            }
            if (truthy(glucose) && glucose >= 140) {
                reasons.add("Elevated Blood Glucose (" + py(glucose) + " mg/dL)");
            }
            if (proteinAbnormal) {
                reasons.add("Urine Proteinuria Detected (Preeclampsia Risk)");
            }
            if (highRiskFlag) {
                reasons.add("High Risk Triage Classification");
            }
            String reason = "Critical high risk detected for " + patientName + ": "
                    + (reasons.isEmpty() ? "Priority maternal biomarkers require emergency attention." : String.join(", ", reasons))
                    + ".";
            return new Assessment(Risk.DANGER, 0.95, patientName, age, indicators, reason,
                    "Critical High Risk Detected — Emergency Protocol & Doctor Auto-Booked. Immediate obstetric emergency care initiated.",
                    signals.isEmpty() ? List.of("critical_risk_detected") : signals);
        }

        if (moderate) {
            List<String> reasons = new ArrayList<>();
            if (truthy(systolic) && truthy(diastolic) && (systolic >= 130 || diastolic >= 85)) {
                reasons.add("Elevated BP (" + systolic + "/" + diastolic + " mmHg)");
            }
            if (truthy(pulse) && pulse >= 100) {
                reasons.add("Mild Tachycardia (" + pulse + " bpm)");
            }
            if (truthy(hb) && hb < 11.0) {
                reasons.add("Mild Anemia (Hb " + py(hb) + " g/dL)");
            }
            if (truthy(glucose) && glucose >= 100) {
                reasons.add("Elevated Glucose (" + py(glucose) + " mg/dL)");
            }
            if (truthy(age) && age >= 35) {
                reasons.add("Advanced Maternal Age (" + age + " Yrs)");
            }
            if (proteinAbnormal) {
                reasons.add("Trace Proteinuria");
            }
            String reason = "Observational pregnancy biomarkers noted for " + patientName + ": "
                    + (reasons.isEmpty() ? "Slight variance from standard prenatal averages." : String.join(", ", reasons))
                    + ".";
            return new Assessment(Risk.MODERATE, 0.68, patientName, age, indicators, reason,
                    "Nearest doctor auto-scheduled. Please confirm your prenatal consultation.",
                    signals.isEmpty() ? List.of("moderate_indicators_detected") : signals);
        }

        return new Assessment(Risk.FINE, 0.20, patientName, age, indicators,
                "Healthy pregnancy report for " + patientName
                        + ": All detected prenatal markers align comfortably within standard healthy prenatal ranges.",
                "Continue routine prenatal care and maintain daily hydration & nutrition.",
                signals.isEmpty() ? List.of("no_critical_signals_detected") : signals);
    }

    // ------------------------------------------------------------------------- helpers

    private static Matcher firstMatch(String text, Pattern... patterns) {
        for (Pattern p : patterns) {
            Matcher m = p.matcher(text);
            if (m.find()) {
                return m;
            }
        }
        return null;
    }

    private static Indicator ind(String name, String value, String range, boolean abnormal, String description) {
        return new Indicator(name, value, range, abnormal ? "abnormal" : "normal", description);
    }

    private static Indicator find(List<Indicator> list, String name, boolean exact) {
        for (Indicator i : list) {
            if (exact ? i.name().equals(name) : i.name().contains(name)) {
                return i;
            }
        }
        return null;
    }

    private static Integer intFrom(Indicator ind, String regex) {
        if (ind == null) {
            return null;
        }
        Matcher m = Pattern.compile(regex).matcher(ind.value());
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static Double doubleFrom(Indicator ind, String regex) {
        if (ind == null) {
            return null;
        }
        Matcher m = Pattern.compile(regex).matcher(ind.value());
        return m.find() ? Double.valueOf(m.group(1)) : null;
    }

    private static boolean truthy(Number n) {
        return n != null && n.doubleValue() != 0.0;
    }

    private static String stem(String filename) {
        String base = filename.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        int dot = base.lastIndexOf('.');
        return dot > 0 ? base.substring(0, dot) : base;
    }

    /** Python {@code str(float)} for the value ranges used here (e.g. 11.0, 10.5). */
    static String py(double v) {
        return Double.toString(v);
    }

    /** Python {@code format(v, "g")}: 6 significant digits, trailing zeros removed. */
    static String g(double v) {
        BigDecimal bd = new BigDecimal(v).round(new MathContext(6)).stripTrailingZeros();
        return bd.toPlainString();
    }
}
