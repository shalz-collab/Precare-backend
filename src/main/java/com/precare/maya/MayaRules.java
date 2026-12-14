package com.precare.maya;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Curated, clinician-reviewable answers for common pregnancy questions. Ported verbatim (same order,
 * same wording) from {@code _fallback_reply} in the original {@code maya_service.py}.
 * Rules are checked before the LLM so safety-critical answers are always deterministic.
 */
public final class MayaRules {

    private MayaRules() {
    }

    private static final List<String> EMERGENCY_KEYWORDS = List.of("heavy bleeding", "severe pain", "faint",
            "unconscious", "chest pain", "leakage", "fluid leak", "water broke");

    private static final Pattern CAFFEINE = p("\\b(tea|coffee|caffeine|green tea|espresso|cappuccino)\\b");
    private static final Pattern FOOD_SAFETY = p("\\b(papaya|pineapple|raw egg|sushi|seafood|fish|unpasteurized|cheese|alcohol|smoke|safe to eat)\\b");
    private static final Pattern SWELLING = p("\\b(swollen|swelling|feet|ankle|edema|puffy|leg cramp|cramps in leg)\\b");
    private static final Pattern ACIDITY = p("\\b(acidity|heartburn|gerd|acid reflux|burning chest|indigestion|gas|bloating)\\b");
    private static final Pattern ANEMIA = p("\\b(hemoglobin|hb|anemia|anaemia|iron|low blood|ferritin)\\b");
    private static final Pattern VITAMINS = p("\\b(vitamin|vitamins|supplement|folic acid|folate|calcium tablet|iron tablet|dha)\\b");
    private static final Pattern TRAVEL = p("\\b(travel\\w*|fly\\w*|flight\\w*|trip\\w*|driv\\w*|car\\w*|seatbelt\\w*|journey\\w*|vacation\\w*|holiday\\w*|transit\\w*)\\b");
    private static final Pattern EXERCISE = p("\\b(ex[ce]{0,2}r[sc]{1,2}i[sc]{1,2}e?s?|workout[s]?|walk|walking|yoga|kegel[s]?|squat[s]?|stretch|stretching|gym|physical\\s*activit\\w*|birth(?:ing)?\\s*ball|pelvic\\s*floor|posture)\\b");
    private static final Pattern HOSPITAL_BAG = p("\\b(hospital bag|delivery bag|pack|packing|what to take to hospital)\\b");
    private static final Pattern WATER_BREAK = p("\\b(water break|water breaks|water broke|water breaking|amniotic fluid|mucus plug|bloody show|labor start)\\b");
    private static final Pattern LIGAMENT = p("\\b(round ligament|groin|pelvic pain|pelvic pressure|pubic pain|lightning crotch)\\b");
    private static final Pattern INTIMACY = p("\\b(sex|intimacy|intercourse|sexual)\\b");
    private static final Pattern POSTPARTUM = p("\\b(breastfeed|breastfeeding|lactation|colostrum|milk supply|postpartum|after delivery|c section recovery|normal recovery)\\b");
    private static final Pattern DIET = p("\\b(diet|food|nutrition|eat|meal|calories|recipe|fruits?|vegetables?|protein|breakfast|lunch|dinner|snack)\\b");
    private static final Pattern CONSULTED = p("\\b(consulted|visited|saw|met|talked to|spoke with)\\s*(?:the|my|a)?\\s*doctor\\b|\\bi have consulted doctor\\b");
    private static final Pattern KICKS = p("\\b(kick|movement|kicks|baby moving|fetal movement)\\b");
    private static final Pattern NAUSEA = p("\\b(nausea|vomit|morning sickness)\\b");
    private static final Pattern SLEEP = p("\\b(back pain|backache|sleep|sleeping position|sleep position)\\b");
    private static final Pattern FEVER = p("\\b(fever|headache|headaches|chills|cold|cough)\\b");
    private static final Pattern BP = p("\\b(bp|blood pressure|hypertension|preeclampsia)\\b");
    private static final Pattern LABOR = p("\\b(labor|labour|contraction|contractions|vbac|c section|normal delivery)\\b");
    private static final Pattern GREETING = p("^(hi|hello|hey|good morning|good afternoon|good evening|maya)\\b");

    private static final Pattern WEEK_A = p("\\b(?:week|wk)\\s*(\\d{1,2})\\b");
    private static final Pattern WEEK_B = p("\\b(\\d{1,2})\\s*(?:th|st|nd|rd)?\\s*(?:weeks?|wks?)\\b");
    private static final Pattern WEEK_IN = p("\\bin\\s*(\\d{1,2})\\b");
    private static final Pattern WEEK_C = p("\\b(\\d{1,2})\\s*(?:th|st|nd|rd)?\\s*week\\b");

    private static Pattern p(String regex) {
        return Pattern.compile(regex);
    }

    /** True if the message describes an emergency symptom (always answered by the rules, never the AI). */
    public static boolean isEmergency(String userMessage) {
        String msg = userMessage.toLowerCase(Locale.ROOT);
        return EMERGENCY_KEYWORDS.stream().anyMatch(msg::contains);
    }

    /** An answer from the topic rules, if any topic matched. Greetings are handled separately. */
    public static Optional<String> topicReply(String userMessage) {
        String msg = userMessage.toLowerCase(Locale.ROOT).strip();

        if (EMERGENCY_KEYWORDS.stream().anyMatch(msg::contains)) {
            return Optional.of("""
                    ⚠️ **Immediate Clinical Attention Recommended**:

                    These symptoms require urgent in-person medical evaluation. Please contact your nearest maternity \
                    hospital emergency department immediately and remain accompanied by a family member or caregiver.""");
        }
        if (find(CAFFEINE, msg)) {
            return Optional.of("""
                    ☕ **Caffeine Guidelines in Pregnancy**:

                    • **Safe Limit**: Health organizations (ACOG/WHO) recommend keeping daily caffeine intake below **200 mg** (roughly 1 to 2 standard cups of brewed coffee or 2–3 cups of black/green tea).
                    • **Tips**: Switch to decaf, herbal infusions (like chamomile or peppermint), or tender coconut water in the afternoon to avoid interfering with iron absorption and sleep.""");
        }
        if (find(FOOD_SAFETY, msg)) {
            return Optional.of("""
                    🥑 **Food Safety & Dietary Precautions**:

                    • **Papaya**: Ripe sweet papaya (yellow/orange) is safe in moderation. Strictly avoid **unripe or semi-ripe green papaya**, as its latex and papain can trigger uterine contractions.
                    • **Pineapple**: Safe in normal culinary quantities. Bromelain is concentrated mainly in the core/stem.
                    • **Strictly Avoid**: Unpasteurized soft cheeses, raw/undercooked eggs, sushi/raw fish, high-mercury fish (shark, swordfish, king mackerel), and alcohol.""");
        }
        if (find(SWELLING, msg)) {
            return Optional.of("""
                    🦶 **Managing Swollen Feet & Leg Cramps**:

                    • **Elevation**: Rest with your feet elevated above heart level for 15–20 minutes several times a day.
                    • **Left-Side Resting**: Lie on your left side to relieve pressure from the inferior vena cava and improve venous return.
                    • **Hydration & Compression**: Drink plenty of water and consider wearing graduated maternity compression stockings.
                    • ⚠️ *Warning Sign*: If swelling is sudden, asymmetrical in one calf, or involves your hands and face, notify your doctor promptly to rule out preeclampsia.""");
        }
        if (find(ACIDITY, msg)) {
            return Optional.of("""
                    🔥 **Relief for Prenatal Acidity & Heartburn**:

                    • **Small, Frequent Meals**: Eat 5–6 small meals throughout the day rather than 3 large ones to avoid gastric distension.
                    • **Timing**: Avoid lying down within 2 hours after meals; keep your head elevated 6 inches with extra pillows while sleeping.
                    • **Soothing Remedies**: Sip cold milk, chew a few fennel seeds (saunf), or drink coconut water.
                    • **Avoid**: Greasy fried foods, strong citrus, excessive chili, carbonated sodas, and chocolate.""");
        }
        if (find(ANEMIA, msg)) {
            return Optional.of("""
                    🩸 **Boosting Hemoglobin (Hb) & Treating Prenatal Anemia**:

                    • **Target Range**: Optimal prenatal hemoglobin is between **11.0 – 14.0 g/dL**.
                    • **Iron-Rich Foods**: Spinach, drumstick leaves (moringa), lentils, beetroot, dates, raisins, pomegranate, jaggery, and eggs/lean meat.
                    • **Enhance Absorption**: Pair iron sources with Vitamin C (lemon juice, oranges, amla).
                    • **Avoid Interference**: Do not take your prenatal iron tablet with milk, tea, or coffee; take it with water or citrus juice.""");
        }
        if (find(VITAMINS, msg)) {
            return Optional.of("""
                    💊 **Essential Prenatal Vitamins & Supplements**:

                    • **Folic Acid (400–800 mcg)**: Crucial in the 1st trimester for neural tube development and spine formation.
                    • **Iron & Calcium**: Taken separately (at different times of the day) as calcium inhibits iron absorption.
                    • **DHA / Omega-3**: Supports fetal brain and retinal development.
                    • **Vitamin D3**: Enhances maternal calcium uptake for fetal bone density.""");
        }
        if (find(TRAVEL, msg)) {
            int week = week(msg, WEEK_A, WEEK_B, WEEK_IN);
            if (week >= 28) {
                return Optional.of("✈️ **Travel Guidance for Week " + week + " (3rd Trimester)**:\n\n"
                        + "Traveling at **Week " + week + "** is generally permitted for low-risk pregnancies, with key precautions:\n\n"
                        + """
                        • **Doctor Clearance & Fit-to-Fly**: Obtain a travel certificate from your obstetrician confirming your estimated due date and uncomplicated status.
                        • **Airlines Cutoffs**: Most domestic airlines permit travel up to 36 weeks (32 weeks for twins), but check carrier guidelines before booking.
                        • **Road Trips & Car Travel**: Stop every 60–90 minutes to step out, walk, and stretch your calves to maintain venous circulation.
                        • **Seatbelt Rule**: Position the lap strap low across your hips *under* your baby bump, with the diagonal strap between your breasts.
                        • **Hydration & Compression**: Wear maternity compression stockings and drink plenty of fluids to prevent deep vein thrombosis (DVT).
                        • **Emergency Preparedness**: Carry your antenatal medical file and identify the nearest maternity hospital at your destination.

                        ⚠️ *Avoid Travel If*: You have high blood pressure, preeclampsia symptoms, vaginal bleeding, or cervical shortening.""");
            }
            return Optional.of("""
                    ✈️ **Travel Safety During Pregnancy**:

                    • **Safest Window**: The 2nd trimester (14–28 weeks) is typically the safest and most comfortable for travel.
                    • **Airlines**: Most airlines allow travel up to 36 weeks with obstetric clearance.
                    • **In Transit**: Wear loose clothing, stay hydrated, wear compression socks, and walk every 60–90 minutes to prevent blood clots.
                    • **Seatbelt Rule**: Position the lap belt low across your hips *under* your bump, and the shoulder strap across your collarbone.""");
        }
        if (find(EXERCISE, msg)) {
            int week = week(msg, WEEK_A, WEEK_C);
            if (week >= 28) {
                return Optional.of("🧘‍♀️ **Safe & Gentle Exercises for Week " + week + " (3rd Trimester)**:\n\n" + """
                        As your baby grows and your center of gravity shifts, focus on pelvic opening and lower back relief:

                        • **Pelvic Floor & Kegels**: 3 sets of 10 contractions daily to prepare the pelvic floor for delivery.
                        • **Birthing Ball Hip Circles & Pelvic Tilts**: Sitting on an exercise ball making gentle circles helps baby's head engage.
                        • **Cat-Cow on All Fours**: Eases lumbar pressure and relieves sciatic nerve strain.
                        • **Tailor Sitting / Butterfly Stretch**: Gently opens inner thighs and pelvic outlet.
                        • **Gentle 15–20 Min Walking**: On flat ground to maintain circulation and reduce foot swelling.

                        ⚠️ *Safety Tips*: Avoid lying flat on your back, heavy lifting, and stop immediately if you feel breathless, dizzy, or notice pelvic pressure.""");
            }
            if (week >= 14) {
                return Optional.of("🧘‍♀️ **Recommended Exercises for Week " + week + " (2nd Trimester)**:\n\n" + """
                        • **Brisk Walking**: 25–30 minutes daily strengthens cardiovascular fitness and stamina.
                        • **Prenatal Yoga & Pelvic Rocking**: Stretches the hamstrings, opens hips, and strengthens back muscles.
                        • **Squats & Wall Sits**: Strengthens glutes and thighs to support extra pregnancy weight.
                        • **Kegel Exercises**: Helps maintain pelvic organ support.

                        💡 *Stay well-hydrated and avoid high-impact jumping or contact sports.*""");
            }
            return Optional.of("""
                    🧘‍♀️ **Safe Prenatal Exercises & Physical Activity**:

                    • **Brisk Walking**: 20–30 minutes daily on level ground.
                    • **Prenatal Yoga & Gentle Stretches**: Relieves muscular tension and calms the nervous system.
                    • **Pelvic Floor (Kegels)**: 10–15 repetitions, 3 times daily.
                    • **Swimming / Water Aerobics**: Takes pressure off joints and provides soothing buoyancy.

                    💡 *Stay hydrated, avoid overheating, and always warm up and cool down gently.*""");
        }
        if (find(HOSPITAL_BAG, msg)) {
            return Optional.of("""
                    🎒 **Hospital Bag Packing Checklist (Pack by Week 35–36)**:

                    • **For Mother**: Medical records, ID/insurance cards, 2–3 nursing gowns, comfortable loose clothes, maternity sanitary pads, non-slip slippers, nursing bra, toiletries, and phone charger.
                    • **For Baby**: 3–4 newborn onesies/sleepsuits, swaddle wraps, newborn diapers, wipes, baby blanket, cap, mittens, and infant car seat for discharge.
                    • **For Birth Partner**: Snacks, water bottle, cash/cards, camera, and spare clothes.""");
        }
        if (find(WATER_BREAK, msg)) {
            return Optional.of("""
                    💧 **Water Breaking (Rupture of Membranes) & Early Labor**:

                    • **Signs**: A sudden gush or a continuous slow trickle of clear or pale fluid from the vagina.
                    • **COAT Assessment**: Note the **C**olor, **O**dor, **A**mount, and **T**ime.
                    • **Immediate Step**: Put on a clean sanitary pad (do not use tampons) and proceed to your maternity hospital, even if you are not yet feeling strong contractions.""");
        }
        if (find(LIGAMENT, msg)) {
            return Optional.of("""
                    ⚡ **Managing Round Ligament & Pelvic Girdle Pain**:

                    • **Causes**: Sharp, stretching aches in the lower abdomen or groin caused by hormones (relaxin) and the expanding uterus.
                    • **Relief**: Move gently when changing positions, apply a warm compress to the area, wear a supportive maternity belly band, and practice gentle pelvic rocking.
                    • ⚠️ *Call Doctor If*: Pain is accompanied by fever, chills, burning urination, or spotting.""");
        }
        if (find(INTIMACY, msg)) {
            return Optional.of("""
                    ❤️ **Intimacy & Sex During Pregnancy**:

                    • In an uncomplicated, low-risk pregnancy, sexual intercourse is completely safe and will not harm the baby (who is cushioned by the amniotic sac and uterine wall).
                    • **When to Abstain**: If you have placenta previa, cervical insufficiency, unexplained vaginal bleeding, or a history of preterm labor. Always follow your obstetrician's personalized advice.""");
        }
        if (find(POSTPARTUM, msg)) {
            return Optional.of("""
                    🤱 **Breastfeeding & Postpartum Essentials**:

                    • **Colostrum**: In the first 2–4 days, your breasts produce nutrient-rich, antibody-dense liquid gold (colostrum) perfectly sized for a newborn's tiny stomach.
                    • **Latching Tip**: Ensure baby takes a deep latch covering the lower areola, not just the nipple.
                    • **Postpartum Care**: Stay well-rested, eat warm balanced meals, stay hydrated with 3+ liters of fluids, and practice gentle sitz baths for perineal healing.""");
        }
        if (find(DIET, msg)) {
            int found = week(msg, WEEK_A, WEEK_C);
            int week = found >= 0 ? found : 20;
            String plan;
            if (week <= 13) {
                plan = """
                        • **Folate & Vitamin B6**: Spinach, lentils, fortified cereals, and bananas to curb early nausea.
                        • **Small, Frequent Meals**: Keeps blood sugar steady and eases morning sickness.
                        • **Hydration**: 8–10 glasses of water, ginger tea, or coconut water.""";
            } else if (week <= 27) {
                plan = """
                        • **Iron-Rich Foods**: Spinach, lentils, beetroot, beans, and lean proteins to support expanding blood volume.
                        • **Calcium & Vitamin D**: Milk, yogurt, paneer, and ragi for baby's bone and teeth calcification.
                        • **Omega-3 Fatty Acids**: Walnuts, chia seeds, and flaxseeds for fetal brain and vision development.
                        • **High Fiber**: Oats, whole grains, and fresh fruits to prevent digestive sluggishness.
                        • **Hydration**: At least 2.5–3 liters of water daily.""";
            } else {
                plan = """
                        • **Complex Carbs & Protein**: Sprouted pulses, eggs/tofu, and quinoa to sustain fetal weight gain.
                        • **Vitamin C & Iron Combo**: Citrus fruits with greens for optimal iron absorption.
                        • **Electrolytes & Fluid**: Fresh fruit juices and tender coconut water to maintain healthy amniotic fluid levels.""";
            }
            return Optional.of("Here is a balanced, nutrient-dense diet recommendation for **Week " + week + "**:\n\n"
                    + plan + "\n\n💡 *Tip: Avoid raw/unpasteurized dairy, excess caffeine, and overly processed salty foods.*");
        }
        if (find(CONSULTED, msg)) {
            return Optional.of("""
                    That's wonderful that you have consulted your doctor! 🩺

                    • Please ensure you follow all medications and clinical instructions given by your obstetrician.
                    • If your doctor advised any specific blood tests, blood pressure tracking, or dietary modifications, keep monitoring them here in PreCare.

                    Feel free to share any instructions or symptoms if you'd like guidance on tracking them!""");
        }
        if (find(KICKS, msg)) {
            return Optional.of("""
                    👶 **Fetal Movement & Kick Counts**:

                    • From around 24–28 weeks, kick counts become regular.
                    • **Standard Goal**: You should feel around 10 distinct movements within 2 hours while resting comfortably on your left side.
                    • If you notice a sudden drop or absence in fetal movements, please contact your maternity clinic promptly for a quick Doppler check.""");
        }
        if (find(NAUSEA, msg)) {
            return Optional.of("""
                    🌸 **Soothing Tips for Nausea**:

                    • Eat dry toast or crackers before getting out of bed.
                    • Sip warm ginger or peppermint tea throughout the day.
                    • Avoid oily, spicy, or heavy foods, and eat smaller meals every 2–3 hours.""");
        }
        if (find(SLEEP, msg)) {
            return Optional.of("""
                    🛌 **Comfort & Sleep Posture**:

                    • Sleep on your **left side** (SOS position) to optimize blood flow to the placenta and uterus.
                    • Place a maternity pillow between your knees and behind your back for lumbar support.
                    • Practice gentle pelvic tilts and avoid lifting heavy weights.""");
        }
        if (find(FEVER, msg)) {
            return Optional.of("""
                    🌡️ **Fever & Headache Care During Pregnancy**:

                    • **Hydration & Rest**: Rest in a cool, quiet room, drink plenty of fluids, and place a cool damp cloth across your forehead.
                    • **Medications**: Avoid NSAIDs (like ibuprofen or aspirin). Only take medications explicitly prescribed by your obstetrician.
                    • **When to seek care**: If your fever rises above 100.4°F (38°C) or if the headache is severe and accompanied by visual spots or facial swelling, please contact your healthcare provider immediately.""");
        }
        if (find(BP, msg)) {
            return Optional.of("""
                    ❤️ **Maternal Blood Pressure Care**:

                    • Healthy prenatal blood pressure is typically below **120/80 mmHg**.
                    • Rest adequately on your left side and limit sodium intake.
                    • If your BP reading is elevated or accompanied by severe headaches, visual spots, or sudden facial swelling, inform your doctor immediately.""");
        }
        if (find(LABOR, msg)) {
            return Optional.of("""
                    🤰 **Labor Signs & Delivery Preparedness**:

                    • **True Labor**: Contractions that occur at regular intervals, get progressively closer, last 30–70 seconds, and do not ease with rest.
                    • **Braxton Hicks**: Irregular 'practice' tightenings that subside when you change position or drink water.
                    • **5-1-1 Rule**: Go to the hospital when contractions are 5 minutes apart, lasting 1 minute each, for at least 1 hour.""");
        }
        return Optional.empty();
    }

    public static boolean isGreeting(String userMessage) {
        return find(GREETING, userMessage.toLowerCase(Locale.ROOT).strip());
    }

    public static String greeting(String firstName) {
        return "Hi " + firstName + "! I'm Maya, your personal maternal health assistant. 💕\n\n" + """
                I can help you with:
                • Weekly nutrition and diet plans 🥗
                • Fetal development milestones 👶
                • Managing pregnancy symptoms 🌸
                • Tracking vitals & lab results 📊

                How are you feeling today?""";
    }

    public static String generic(String firstName) {
        return "Hi " + firstName + "! I'm here to support your prenatal wellness journey. You can ask me anything about "
                + "weekly diet plans, fetal growth milestones, managing pregnancy symptoms, labor preparedness, or "
                + "tracking your vitals. What would you like to know?";
    }

    private static boolean find(Pattern p, String s) {
        return p.matcher(s).find();
    }

    /** First week number matched by the patterns in order; -1 when none (or 0, which Python treats as absent). */
    private static int week(String msg, Pattern... patterns) {
        for (Pattern p : patterns) {
            Matcher m = p.matcher(msg);
            if (m.find()) {
                int w = Integer.parseInt(m.group(1));
                return w == 0 ? -1 : w;
            }
        }
        return -1;
    }
}
