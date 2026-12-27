package com.impulsecourt.service;

import com.impulsecourt.preset.PresetCatalog;
import com.impulsecourt.preset.PresetCatalog.CartItem;
import com.impulsecourt.preset.PresetCatalog.CrossAppEvidence;
import com.impulsecourt.preset.PresetCatalog.FitbitSnapshot;
import com.impulsecourt.preset.PresetCatalog.ScenarioPreset;
import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.VisionParseResult;
import com.impulsecourt.service.CourtService.InterceptRequest;
import com.impulsecourt.service.CourtService.InterceptResponse;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Day 4 — Real Cart Screenshot Parser powered by Sarvam Vision ({@code POST /doc-ai/v1/job/parse}).
 * <p>
 * Accepts real Swiggy, Zomato, Zepto, Blinkit, or Amazon cart screenshots (PNG/JPEG/WEBP/PDF),
 * invokes Sarvam Document AI parse + status polling + results extraction, and converts raw OCR
 * text into a structured ImpulseCourt cart &amp; {@link ScenarioPreset} ready to hydrate the
 * Virtual Phone or trigger an immediate checkout interception.
 */
@Service
public class SarvamVisionService {

    private static final int MAX_UPLOAD_BYTES = 10 * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".webp", ".pdf");

    private static final Pattern TIME_PATTERN = Pattern.compile("\\b(1[0-2]|0?[1-9]):([0-5][0-9])\\s*([AaPp][Mm])\\b");
    private static final Pattern PRICE_WITH_CURRENCY = Pattern.compile(
            "(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern TRAILING_PRICE_ONLY = Pattern.compile(
            "^\\s*(?:₹|Rs\\.?|INR)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern END_OF_LINE_PRICE = Pattern.compile(
            "^(.*?)\\s+(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern QTY_SUFFIX_PATTERN = Pattern.compile(
            "^(.*?)\\s*(?:x|\\*)\\s*([1-9][0-9]?)\\s*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern QTY_PREFIX_PATTERN = Pattern.compile(
            "^([1-9][0-9]?)\\s*(?:x|\\*)\\s*(.+)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<String> FEE_KEYWORDS = List.of(
            "delivery fee", "delivery partner", "delivery charge", "platform fee",
            "handling charge", "handling fee", "packaging", "surge", "rain fee",
            "late night", "gst", "tax", "restaurant charge", "small cart", "convenience fee"
    );

    private static final List<String> GRAND_TOTAL_KEYWORDS = List.of(
            "to pay", "grand total", "total payable", "order total", "bill total",
            "amount payable", "net payable", "final total", "pay ₹", "proceed to pay"
    );

    private static final List<String> SUMMARY_SKIP_KEYWORDS = List.of(
            "item total", "sub total", "subtotal", "you save", "saved", "discount",
            "coupon", "promo", "offer applied", "free delivery", "tip your", "add tip",
            "checkout time", "bill details", "bill summary", "cart summary", "order summary"
    );

    private static final List<String> DESSERT_KEYWORDS = List.of(
            "choco lava", "lava cake", "cake", "ice cream", "brownie", "dessert",
            "gulab jamun", "pastry", "waffle", "donut", "doughnut", "chocolate",
            "ferrero", "sundae", "tiramisu", "cheesecake", "magnum", "kulfi"
    );

    private static final List<String> SNACK_KEYWORDS = List.of(
            "chips", "lay's", "lays", "pringles", "nachos", "fries", "popcorn",
            "kurkure", "doritos", "nuggets", "wings", "momos", "garlic bread"
    );

    private static final List<String> CAFFEINE_KEYWORDS = List.of(
            "red bull", "monster", "energy drink", "sting", "cold brew", "espresso"
    );

    private static final List<String> SUGAR_DRINK_KEYWORDS = List.of(
            "cold coffee", "frappe", "shake", "milkshake", "coca-cola", "coke",
            "pepsi", "sprite", "thums up", "cola", "mojito", "boba"
    );

    private static final List<String> COMFORT_CARB_KEYWORDS = List.of(
            "pizza", "burger", "pasta", "mac and cheese", "loaded", "biryani"
    );

    private static final List<String> ESSENTIAL_GROCERY_KEYWORDS = List.of(
            "milk", "eggs", "egg", "bread", "atta", "curd", "yogurt", "paneer",
            "oats", "banana", "apple", "tomato", "onion", "potato", "spinach", "dal", "rice"
    );

    private static final List<String> HOMESTYLE_MEAL_KEYWORDS = List.of(
            "thali", "dal", "roti", "phulka", "khichdi", "idli", "poha", "salad", "rajma", "chawal"
    );

    private final SarvamAiClient sarvamAiClient;
    private final CourtService courtService;
    private final PresetCatalog presetCatalog;

    public SarvamVisionService(
            SarvamAiClient sarvamAiClient,
            CourtService courtService,
            PresetCatalog presetCatalog
    ) {
        this.sarvamAiClient = sarvamAiClient;
        this.courtService = courtService;
        this.presetCatalog = presetCatalog;
    }

    public record VisionParseOptions(
            String languageCode,
            String hintText,
            boolean autoIntercept,
            Double sleepHours,
            Integer hrvStressScore,
            Integer stepsToday,
            String persona,
            String responseLanguageCode
    ) {}

    public record ParsedCartDetails(
            String appName,
            String merchantName,
            String checkoutTimeLabel,
            int itemSubtotalInr,
            int feesAndSurgeInr,
            int totalInr,
            double lazinessTaxPercent,
            List<CartItem> items
    ) {}

    public record VisionCartParseResponse(
            String detectedAppName,
            String merchantName,
            String checkoutTimeLabel,
            int itemSubtotalInr,
            int feesAndSurgeInr,
            int totalInr,
            double lazinessTaxPercent,
            List<CartItem> items,
            ScenarioPreset scenario,
            VisionParseResult vision,
            InterceptResponse autoInterceptResult,
            Instant parsedAt
    ) {}

    public VisionCartParseResponse parseCartScreenshot(
            byte[] fileBytes,
            String filename,
            VisionParseOptions options,
            String clientIp
    ) {
        validateUpload(fileBytes, filename);
        VisionParseOptions effectiveOptions = options != null
                ? options
                : new VisionParseOptions("en-IN", null, false, null, null, null, "didi", "hi-IN");

        String effectiveFilename = (filename == null || filename.isBlank()) ? "cart-screenshot.png" : filename.trim();
        VisionParseResult visionResult = sarvamAiClient.parseDocumentWithVision(
                null,
                fileBytes,
                effectiveFilename,
                effectiveOptions.languageCode(),
                effectiveOptions.hintText(),
                clientIp
        );

        ParsedCartDetails parsed = parseReceiptText(visionResult.extractedText(), effectiveFilename);
        ScenarioPreset hydratedScenario = buildHydratedScenario(parsed, effectiveOptions);

        InterceptResponse autoInterceptResult = null;
        if (effectiveOptions.autoIntercept()) {
            InterceptRequest interceptRequest = new InterceptRequest(
                    hydratedScenario.id(),
                    hydratedScenario.appName(),
                    hydratedScenario.merchantName(),
                    hydratedScenario.checkoutTimeLabel(),
                    hydratedScenario.totalInr(),
                    hydratedScenario.fitbit().sleepHours(),
                    hydratedScenario.fitbit().hrvStressScore(),
                    hydratedScenario.fitbit().stepsToday(),
                    hydratedScenario.items(),
                    hydratedScenario.crossAppEvidence(),
                    effectiveOptions.responseLanguageCode(),
                    null,
                    effectiveOptions.persona()
            );
            autoInterceptResult = courtService.interceptCheckout(interceptRequest, clientIp);
        }

        return new VisionCartParseResponse(
                parsed.appName(),
                parsed.merchantName(),
                parsed.checkoutTimeLabel(),
                parsed.itemSubtotalInr(),
                parsed.feesAndSurgeInr(),
                parsed.totalInr(),
                parsed.lazinessTaxPercent(),
                parsed.items(),
                hydratedScenario,
                visionResult,
                autoInterceptResult,
                Instant.now()
        );
    }

    /**
     * Converts raw Sarvam Vision OCR text from any Indian delivery/quick-commerce cart screenshot
     * into structured cart items, fees, grand total, and detected app/merchant metadata.
     */
    public ParsedCartDetails parseReceiptText(String rawText, String filename) {
        String text = rawText == null ? "" : rawText;
        List<String> lines = text.lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .toList();

        String appName = detectAppName(text, filename);
        String checkoutTime = detectCheckoutTime(text);
        String merchantName = detectMerchantName(lines, appName);

        List<CartItem> items = new ArrayList<>();
        int feesTotal = 0;
        int explicitGrandTotal = 0;
        int explicitItemSubtotal = 0;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String lower = line.toLowerCase(Locale.ROOT);

            // Check if price is on the same line or directly on the next line
            Integer inlinePrice = extractLastPrice(line);
            String candidateLabel = line;
            boolean consumedNextLine = false;

            if (inlinePrice == null && i + 1 < lines.size()) {
                Integer nextLineStandalonePrice = extractStandalonePrice(lines.get(i + 1));
                if (nextLineStandalonePrice != null && !isAppHeaderOnly(line, appName)) {
                    inlinePrice = nextLineStandalonePrice;
                    consumedNextLine = true;
                }
            }

            if (inlinePrice == null || inlinePrice <= 0) {
                continue;
            }

            if (consumedNextLine) {
                i++;
            }

            if (containsAny(lower, GRAND_TOTAL_KEYWORDS)) {
                explicitGrandTotal = inlinePrice;
                continue;
            }
            if (lower.contains("item total") || lower.contains("subtotal") || lower.contains("sub total")) {
                explicitItemSubtotal = inlinePrice;
                continue;
            }
            if (containsAny(lower, FEE_KEYWORDS)) {
                feesTotal += inlinePrice;
                continue;
            }
            if (containsAny(lower, SUMMARY_SKIP_KEYWORDS)) {
                continue;
            }

            // Strip trailing price from candidate label if it was on the same line
            String cleanedName = consumedNextLine ? candidateLabel : stripTrailingPrice(candidateLabel);
            cleanedName = cleanedName.replaceAll("[|•·]+", " ").replaceAll("\\s{2,}", " ").trim();
            if (cleanedName.length() < 2 || isAppHeaderOnly(cleanedName, appName)) {
                continue;
            }

            int quantity = 1;
            Matcher suffixQty = QTY_SUFFIX_PATTERN.matcher(cleanedName);
            Matcher prefixQty = QTY_PREFIX_PATTERN.matcher(cleanedName);
            if (suffixQty.matches()) {
                cleanedName = suffixQty.group(1).trim();
                quantity = parsePositiveInt(suffixQty.group(2), 1);
            } else if (prefixQty.matches()) {
                quantity = parsePositiveInt(prefixQty.group(1), 1);
                cleanedName = prefixQty.group(2).trim();
            }

            if (cleanedName.isBlank()) {
                continue;
            }

            String tag = classifyItemTag(cleanedName);
            items.add(new CartItem(cleanedName, quantity, inlinePrice, tag));
        }

        int computedItemsSum = items.stream().mapToInt(CartItem::priceInr).sum();
        int itemSubtotal = computedItemsSum > 0
                ? computedItemsSum
                : (explicitItemSubtotal > 0 ? explicitItemSubtotal : Math.max(0, explicitGrandTotal - feesTotal));

        int totalInr;
        if (explicitGrandTotal > 0) {
            totalInr = explicitGrandTotal;
            if (feesTotal == 0 && itemSubtotal > 0 && explicitGrandTotal > itemSubtotal) {
                feesTotal = explicitGrandTotal - itemSubtotal;
            }
        } else {
            totalInr = itemSubtotal + feesTotal;
        }

        if (items.isEmpty()) {
            int fallbackTotal = totalInr > 0 ? totalInr : 399;
            items.add(new CartItem(merchantName + " Cart Order", 1, fallbackTotal, classifyItemTag(merchantName)));
            itemSubtotal = fallbackTotal;
            totalInr = fallbackTotal + feesTotal;
        }

        double lazinessTaxPct = itemSubtotal > 0
                ? Math.round((feesTotal * 1000.0) / itemSubtotal) / 10.0
                : 0.0;

        return new ParsedCartDetails(
                appName,
                merchantName,
                checkoutTime,
                itemSubtotal,
                feesTotal,
                totalInr,
                lazinessTaxPct,
                List.copyOf(items)
        );
    }

    private ScenarioPreset buildHydratedScenario(ParsedCartDetails parsed, VisionParseOptions options) {
        ScenarioPreset base = presetCatalog.findById(resolveBasePresetId(parsed.appName()))
                .orElseGet(presetCatalog::getDefaultPreset);

        double sleepHours = options.sleepHours() != null ? options.sleepHours() : base.fitbit().sleepHours();
        int hrvStress = options.hrvStressScore() != null ? options.hrvStressScore() : base.fitbit().hrvStressScore();
        int stepsToday = options.stepsToday() != null ? options.stepsToday() : base.fitbit().stepsToday();
        int restingHr = hrvStress >= 70 ? 82 : 65;
        String burnoutBanner = (hrvStress >= 70 || sleepHours < 5.5)
                ? String.format(Locale.ROOT, "Vision-scanned cart during elevated fatigue (%.1fh sleep, Stress %d/100)", sleepHours, hrvStress)
                : String.format(Locale.ROOT, "Balanced recovery (%.1fh sleep, %d steps)", sleepHours, stepsToday);

        int localAlternative = Math.min(120, Math.max(50, (int) Math.round(parsed.totalInr() * 0.25)));
        List<CrossAppEvidence> evidence = base.crossAppEvidence();

        String firstItem = parsed.items().isEmpty() ? "cart" : parsed.items().get(0).name();
        String defaultOpening = String.format(
                "Order, order! Sarvam Vision scanned your %s cart from %s (₹%d including ₹%d fees) for %s. "
                        + "Fitbit shows %.1fh sleep & %d/100 stress—defend this purchase in 100 seconds!",
                parsed.appName(),
                parsed.merchantName(),
                parsed.totalInr(),
                parsed.feesAndSurgeInr(),
                firstItem,
                sleepHours,
                hrvStress
        );

        return new ScenarioPreset(
                base.id(),
                "Vision Scanned: " + parsed.merchantName(),
                String.format(Locale.ROOT, "Parsed via Sarvam Vision • %d item(s) • ₹%d fees (%.1f%% Laziness Tax)",
                        parsed.items().size(), parsed.feesAndSurgeInr(), parsed.lazinessTaxPercent()),
                parsed.appName(),
                parsed.merchantName(),
                parsed.checkoutTimeLabel(),
                parsed.itemSubtotalInr(),
                parsed.feesAndSurgeInr(),
                parsed.totalInr(),
                localAlternative,
                "Home meal or ₹" + localAlternative + " local alternative (saves ₹" + Math.max(0, parsed.totalInr() - localAlternative) + ")",
                true,
                parsed.items(),
                new FitbitSnapshot(sleepHours, hrvStress, stepsToday, restingHr, burnoutBanner),
                evidence,
                defaultOpening
        );
    }

    private static void validateUpload(byte[] fileBytes, String filename) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new IllegalArgumentException("Screenshot file must not be empty");
        }
        if (fileBytes.length > MAX_UPLOAD_BYTES) {
            throw new IllegalArgumentException("Screenshot file exceeds maximum allowed size of 10 MB");
        }
        if (filename != null && !filename.isBlank()) {
            String lower = filename.trim().toLowerCase(Locale.ROOT);
            int dot = lower.lastIndexOf('.');
            if (dot >= 0) {
                String ext = lower.substring(dot);
                if (!ALLOWED_EXTENSIONS.contains(ext)) {
                    throw new IllegalArgumentException(
                            "Unsupported screenshot format '" + ext + "'. Supported formats: PNG, JPG, JPEG, WEBP, PDF"
                    );
                }
            }
        }
    }

    static String detectAppName(String text, String filename) {
        String combined = ((text == null ? "" : text) + " " + (filename == null ? "" : filename)).toLowerCase(Locale.ROOT);
        if (combined.contains("instamart")) return "Swiggy Instamart";
        if (combined.contains("swiggy")) return "Swiggy";
        if (combined.contains("zomato")) return "Zomato";
        if (combined.contains("zepto")) return "Zepto";
        if (combined.contains("blinkit")) return "Blinkit";
        if (combined.contains("amazon")) return "Amazon";
        return "Swiggy";
    }

    private static String resolveBasePresetId(String appName) {
        String lower = appName == null ? "" : appName.toLowerCase(Locale.ROOT);
        if (lower.contains("zomato")) return "zomato-office-stress-binge";
        if (lower.contains("zepto") || lower.contains("blinkit") || lower.contains("instamart")) return "zepto-late-night-snacks";
        return "swiggy-midnight-craving";
    }

    static String detectCheckoutTime(String text) {
        if (text != null) {
            Matcher m = TIME_PATTERN.matcher(text);
            if (m.find()) {
                return m.group(1) + ":" + m.group(2) + " " + m.group(3).toUpperCase(Locale.ROOT);
            }
        }
        return ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
                .format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH));
    }

    private static String detectMerchantName(List<String> lines, String appName) {
        String lowerApp = appName.toLowerCase(Locale.ROOT);
        for (int i = 0; i < Math.min(lines.size(), 6); i++) {
            String line = lines.get(i);
            String lower = line.toLowerCase(Locale.ROOT);
            if (isAppHeaderOnly(line, appName)) {
                continue;
            }
            if (extractLastPrice(line) != null || lower.startsWith("checkout time") || lower.contains("bill details")
                    || lower.contains("order summary") || lower.contains("cart summary")) {
                continue;
            }
            if (line.length() >= 3 && line.length() <= 72) {
                return line;
            }
        }
        if (lowerApp.contains("zepto")) return "Zepto Superstore";
        if (lowerApp.contains("blinkit")) return "Blinkit Express Store";
        if (lowerApp.contains("amazon")) return "Amazon Fresh Cart";
        if (lowerApp.contains("zomato")) return "Zomato Restaurant";
        return appName + " Kitchen";
    }

    private static boolean isAppHeaderOnly(String line, String appName) {
        String clean = line.replaceAll("[^a-zA-Z0-9 ]", "").trim().toLowerCase(Locale.ROOT);
        return clean.equals(appName.toLowerCase(Locale.ROOT))
                || clean.equals("swiggy")
                || clean.equals("zomato")
                || clean.equals("zepto")
                || clean.equals("blinkit")
                || clean.equals("amazon")
                || clean.equals("cart")
                || clean.equals("your cart");
    }

    private static Integer extractLastPrice(String line) {
        Matcher matcher = PRICE_WITH_CURRENCY.matcher(line);
        Integer last = null;
        while (matcher.find()) {
            last = parseRupeeAmount(matcher.group(1));
        }
        return last;
    }

    private static Integer extractStandalonePrice(String line) {
        Matcher matcher = TRAILING_PRICE_ONLY.matcher(line);
        if (matcher.matches()) {
            return parseRupeeAmount(matcher.group(1));
        }
        return null;
    }

    private static String stripTrailingPrice(String line) {
        Matcher matcher = END_OF_LINE_PRICE.matcher(line);
        if (matcher.matches()) {
            return matcher.group(1).trim();
        }
        return PRICE_WITH_CURRENCY.matcher(line).replaceAll("").trim();
    }

    private static Integer parseRupeeAmount(String rawNumber) {
        if (rawNumber == null || rawNumber.isBlank()) {
            return null;
        }
        try {
            double val = Double.parseDouble(rawNumber.replace(",", "").trim());
            int rounded = (int) Math.round(val);
            return rounded > 0 && rounded < 500_000 ? rounded : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static int parsePositiveInt(String raw, int fallback) {
        try {
            int val = Integer.parseInt(raw.trim());
            return val > 0 ? val : fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }

    static String classifyItemTag(String itemName) {
        String lower = itemName == null ? "" : itemName.toLowerCase(Locale.ROOT);
        if (containsAny(lower, DESSERT_KEYWORDS)) return "indulgence-dessert";
        if (containsAny(lower, CAFFEINE_KEYWORDS)) return "midnight-caffeine";
        if (containsAny(lower, SUGAR_DRINK_KEYWORDS)) return "sugar-spike";
        if (containsAny(lower, SNACK_KEYWORDS)) return "mindless-snack";
        if (containsAny(lower, ESSENTIAL_GROCERY_KEYWORDS)) return "essential-grocery";
        if (containsAny(lower, HOMESTYLE_MEAL_KEYWORDS)) return "homestyle-meal";
        if (containsAny(lower, COMFORT_CARB_KEYWORDS)) return "comfort-carb";
        return "heavy-meal";
    }

    private static boolean containsAny(String haystack, List<String> needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
