package com.impulsecourt.preset;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Curated Indian quick-commerce & food-delivery presets paired with Fitbit biometric signals
 * and cross-app Zepto/Zomato/Swiggy meal & grocery history.
 */
@Component
public class PresetCatalog {

    public static final int DEFAULT_DAILY_STEP_GOAL = 8000;

    public record CartItem(
            String name,
            int quantity,
            int priceInr,
            String tag
    ) {}

    public record FitbitSnapshot(
            double sleepHours,
            int hrvStressScore,
            int stepsToday,
            int dailyStepGoal,
            int restingHeartRateBpm,
            String burnoutBanner
    ) {
        public FitbitSnapshot {
            if (dailyStepGoal <= 0) {
                dailyStepGoal = DEFAULT_DAILY_STEP_GOAL;
            }
        }

        public FitbitSnapshot(
                double sleepHours,
                int hrvStressScore,
                int stepsToday,
                int restingHeartRateBpm,
                String burnoutBanner
        ) {
            this(sleepHours, hrvStressScore, stepsToday, DEFAULT_DAILY_STEP_GOAL, restingHeartRateBpm, burnoutBanner);
        }

        public int remainingStepsForGoal() {
            return Math.max(0, dailyStepGoal - stepsToday);
        }

        public boolean isDailyGoalMet() {
            return stepsToday >= dailyStepGoal;
        }
    }

    public record CrossAppEvidence(
            String sourceApp,
            String timeAgoLabel,
            String summary,
            int amountInr,
            List<String> items
    ) {}

    public record ScenarioPreset(
            String id,
            String title,
            String subtitle,
            String appName,
            String merchantName,
            String checkoutTimeLabel,
            int itemSubtotalInr,
            int feesAndSurgeInr,
            int totalInr,
            int healthierLocalAlternativeInr,
            String suggestedAlternativeLabel,
            boolean cheatPassEligible,
            List<CartItem> items,
            FitbitSnapshot fitbit,
            List<CrossAppEvidence> crossAppEvidence,
            String defaultProsecutorOpening
    ) {}

    private final Map<String, ScenarioPreset> presetsById = new LinkedHashMap<>();

    public PresetCatalog() {
        register(new ScenarioPreset(
                "swiggy-midnight-craving",
                "Midnight Biryani + Choco Lava",
                "Flagship 12:42 AM stress-craving intercept with fresh Zepto groceries sitting at home",
                "Swiggy",
                "Behrouz Biryani & Oven Story",
                "12:42 AM",
                554,
                61,
                615,
                50,
                "Home Paneer Bhurji (from yesterday's Zepto haul) or ₹50 warm masala milk",
                false,
                List.of(
                        new CartItem("Royal Dum Chicken Biryani (Full)", 1, 465, "heavy-meal"),
                        new CartItem("Molten Choco Lava Cake", 1, 89, "indulgence-dessert")
                ),
                new FitbitSnapshot(
                        4.9,
                        88,
                        2840,
                        84,
                        "Severe sleep debt (4.9h) + late-night cortisol spike (Stress 88/100)"
                ),
                List.of(
                        new CrossAppEvidence(
                                "Zepto",
                                "18 hours ago",
                                "Fresh groceries delivered to kitchen",
                                412,
                                List.of("Malai Paneer 200g", "Whole Wheat Atta", "Farm Eggs (12)", "Greek Yogurt")
                        ),
                        new CrossAppEvidence(
                                "Zomato",
                                "8 hours ago",
                                "Afternoon lunch bowl delivered",
                                340,
                                List.of("Homestyle Rajma Chawal Bowl", "Buttermilk")
                        )
                ),
                "Order, order! Raat ke 12:42 baj rahe hain, tumhara Fitbit stress 88 pe hai aur sirf 4.9 ghante neend hui hai. ₹615 ka Biryani plus ₹89 Choco Lava cart hai, jabki 18 ghante pehle Zepto se paneer aur eggs aaye the! 100 seconds hain—batao yeh bhookh hai ya stress?"
        ));

        register(new ScenarioPreset(
                "zomato-office-stress-binge",
                "4:30 PM Deadline Stress Pizza",
                "Post-meeting burnout checkout packed with surge fees & sugary add-ons",
                "Zomato",
                "La Pino'z Pizza",
                "4:35 PM",
                715,
                70,
                785,
                60,
                "Complete Fitbit daily step goal + ₹60 local filter coffee & roasted makhana",
                false,
                List.of(
                        new CartItem("Cheesy 7 Medium Pizza", 1, 515, "comfort-carb"),
                        new CartItem("Hazelnut Cold Coffee (Large)", 1, 200, "sugar-spike")
                ),
                new FitbitSnapshot(
                        6.1,
                        82,
                        3150,
                        81,
                        "Afternoon HRV dip (Stress 82/100) after 3 hours sedentary"
                ),
                List.of(
                        new CrossAppEvidence(
                                "Swiggy",
                                "6 hours ago",
                                "Morning brunch delivered",
                                285,
                                List.of("Masala Dosa", "Filter Coffee")
                        ),
                        new CrossAppEvidence(
                                "Zepto",
                                "24 hours ago",
                                "Office desk snacks stocked",
                                320,
                                List.of("Protein Bars (Pack of 4)", "Roasted Almonds")
                        )
                ),
                "Court is in session! Shaam ke 4:35 par ₹785 ka Cheesy Pizza aur Cold Coffee? Fitbit dikha raha hai tum 3 ghante se hilay bhi nahi ho aur stress 82/100 hai—pantry mein Zepto ke protein bars pade hain. Apna case argue karo!"
        ));

        register(new ScenarioPreset(
                "zepto-late-night-snacks",
                "11:55 PM Free-Delivery Padding Trap",
                "Needed ₹85 Milk & Eggs, padded ₹370 ice cream, Red Bull & chips just to waive ₹30 delivery",
                "Zepto",
                "Zepto Superstore (9 mins)",
                "11:55 PM",
                455,
                35,
                490,
                85,
                "Trim junk padding & keep only ₹85 Amul Milk + Farm Eggs (saves ₹370!)",
                false,
                List.of(
                        new CartItem("Amul Taaza Milk 500ml + Farm Eggs (6)", 1, 85, "essential-grocery"),
                        new CartItem("Belgian Dark Chocolate Ice Cream Tub", 1, 210, "indulgence-dessert"),
                        new CartItem("Red Bull Energy Drink (250ml)", 1, 105, "midnight-caffeine"),
                        new CartItem("Lay's Magic Masala (Party Pack)", 1, 55, "mindless-snack")
                ),
                new FitbitSnapshot(
                        5.4,
                        79,
                        4120,
                        78,
                        "Sleep window breached — Red Bull at 11:55 PM risks <4h sleep"
                ),
                List.of(
                        new CrossAppEvidence(
                                "Zepto",
                                "30 hours ago",
                                "Healthy breakfast & fruit order",
                                360,
                                List.of("Bananas (6)", "Rolled Oats", "Peanut Butter")
                        )
                ),
                "Ruko zara! ₹85 ke Milk aur Eggs lene aaye the, aur ₹30 delivery bachane ke chakkar mein ₹370 ka ice cream, chips aur Red Bull bhar liya? Kal 5.4 ghante soye the—junk hatao ya apna case argue karo!"
        ));

        register(new ScenarioPreset(
                "swiggy-legit-party-pass",
                "Friday Watch-Party Feast (4 Friends)",
                "Healthy sleep & low stress social celebration — eligible for 1/Week Cheat Pass",
                "Swiggy",
                "Truffles & Empire Kitchen",
                "8:30 PM",
                1175,
                65,
                1240,
                1240,
                "Approve using your 1/Week Golden Cheat/Party Pass (₹310/person)",
                true,
                List.of(
                        new CartItem("Peri-Peri Chicken Burgers (x4)", 4, 880, "group-meal"),
                        new CartItem("Loaded Fries Platter (Shareable)", 1, 295, "group-share")
                ),
                new FitbitSnapshot(
                        7.6,
                        34,
                        8420,
                        63,
                        "Recovered & active (7.6h sleep, 8,420 steps, Stress 34/100)"
                ),
                List.of(
                        new CrossAppEvidence(
                                "Zomato",
                                "7 hours ago",
                                "Light lunch salad",
                                230,
                                List.of("Grilled Paneer Salad")
                        )
                ),
                "Court notices a ₹1,240 Swiggy order at 8:30 PM, lekin Fitbit score clean hai—7.6 ghante sleep aur 8,420 steps! Kya yeh genuine friends watch-party hai? Bolo, aur apna Weekly Golden Cheat Pass claim karo!"
        ));

        register(new ScenarioPreset(
                "zomato-genuine-thali",
                "9:05 PM Homestyle Dal-Roti Thali",
                "0 orders today, 0 Zepto groceries in 48h, ≤₹240 survival cap & zero dessert — passes fact-check!",
                "Zomato",
                "Ghar Ka Swad — Homestyle Kitchen",
                "9:05 PM",
                195,
                20,
                215,
                215,
                "Clean ₹215 homestyle meal within ≤₹240 survival cap — eligible for instant unlock",
                false,
                List.of(
                        new CartItem("Phulka Dal-Sabzi Homestyle Thali", 1, 195, "clean-meal")
                ),
                new FitbitSnapshot(
                        7.5,
                        38,
                        7920,
                        64,
                        "Recovered & active (7.5h sleep, 7,920 steps, Stress 38/100)"
                ),
                List.of(),
                "Court check: aaj zero orders hain, pichle 48 ghante mein koi Zepto grocery nahi aayi, aur ₹215 ki simple dal-roti thali hai bina kisi dessert ke. Bas confirm karo ki kitchen khali hai—unlock kar dungi!"
        ));
    }

    private void register(ScenarioPreset preset) {
        presetsById.put(preset.id(), preset);
    }

    public List<ScenarioPreset> listAll() {
        return List.copyOf(presetsById.values());
    }

    public Optional<ScenarioPreset> findById(String presetId) {
        if (presetId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(presetsById.get(presetId.trim()));
    }

    public ScenarioPreset getDefaultPreset() {
        return presetsById.get("swiggy-midnight-craving");
    }
}
