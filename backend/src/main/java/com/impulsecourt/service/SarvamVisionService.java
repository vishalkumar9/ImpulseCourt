package com.impulsecourt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.impulsecourt.preset.PresetCatalog;
import com.impulsecourt.preset.PresetCatalog.CartItem;
import com.impulsecourt.preset.PresetCatalog.CrossAppEvidence;
import com.impulsecourt.preset.PresetCatalog.FitbitSnapshot;
import com.impulsecourt.preset.PresetCatalog.ScenarioPreset;
import com.impulsecourt.sarvam.SarvamAiClient;
import com.impulsecourt.sarvam.SarvamModels.ExecutionMode;
import com.impulsecourt.sarvam.SarvamModels.VisionParseResult;
import com.impulsecourt.service.CourtService.InterceptRequest;
import com.impulsecourt.service.CourtService.InterceptResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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

    private static final Logger log = LoggerFactory.getLogger(SarvamVisionService.class);

    private static final int MAX_UPLOAD_BYTES = 10 * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".webp", ".pdf");

    private static final Pattern TIME_PATTERN = Pattern.compile("\\b(1[0-2]|0?[1-9]):([0-5][0-9])\\s*([AaPp][Mm])\\b");
    private static final Pattern STATUS_CLOCK_PATTERN = Pattern.compile("^\\s*([01]?[0-9]|2[0-3]):([0-5][0-9])\\s*$");
    private static final Pattern PURE_SMALL_NUMBER_PATTERN = Pattern.compile("^\\s*[0-9]{1,3}\\s*%?\\s*$");
    private static final Pattern PUNCTUATION_ONLY_PATTERN = Pattern.compile("^[^a-zA-Z0-9]+$");
    private static final Pattern CARRIER_TOKEN_PATTERN = Pattern.compile("^(?i)(?:5g|4g|3g|lte|volte|wifi|wi-fi|sos)$");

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
    private static final Pattern PAY_BUTTON_PATTERN = Pattern.compile(
            "(?i)\\bpay\\s*(?:₹|rs\\.?|inr)\\s*[0-9]"
    );
    private static final Pattern STEPPER_QTY_STANDALONE_PATTERN = Pattern.compile(
            "^\\s*[-–—−]\\s*([1-9][0-9]?)\\s*\\+\\s*$"
    );
    private static final Pattern STEPPER_QTY_INLINE_PATTERN = Pattern.compile(
            "\\s*[-–—−]\\s*([1-9][0-9]?)\\s*\\+\\s*"
    );
    private static final Pattern QTY_SUFFIX_PATTERN = Pattern.compile(
            "^(.*?)\\s*(?:x|\\*|×)\\s*([1-9][0-9]?)\\s*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern QTY_PREFIX_PATTERN = Pattern.compile(
            "^([1-9][0-9]?)\\s*(?:x|\\*|×)\\s*(.+)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<String> FEE_KEYWORDS = List.of(
            "delivery fee", "delivery partner", "delivery charge", "platform fee",
            "handling charge", "handling fee", "packaging", "surge", "rain fee",
            "late night", "gst", "tax", "restaurant charge", "small cart", "convenience fee"
    );

    private static final List<String> GRAND_TOTAL_KEYWORDS = List.of(
            "to pay", "grand total", "total payable", "order total", "bill total",
            "amount payable", "net payable", "final total", "pay ₹", "pay₹", "pay rs", "pay inr",
            "proceed to pay", "place order", "slide to pay"
    );

    private static final List<String> SUMMARY_SKIP_KEYWORDS = List.of(
            "item total", "sub total", "subtotal", "you save", "saved", "discount",
            "coupon", "promo", "offer applied", "free delivery", "tip your", "add tip",
            "checkout time", "bill details", "bill summary", "cart summary", "order summary"
    );

    private static final List<String> UPSELL_SECTION_KEYWORDS = List.of(
            "complete your meal", "frequently bought", "people also ordered", "recommended for you",
            "you might also like", "before you checkout", "last minute add", "add more items",
            "pair it with", "also try", "savings corner", "don't forget", "craving something"
    );

    private static final List<String> PROMO_SKIP_KEYWORDS = List.of(
            "one membership", "membership", "renew", "last plan", "zomato gold", "zepto pass",
            "swiggy one", "super saver", "saved!", "you saved", "save ₹", "offer applied",
            "coupon", "apply coupon", "free delivery", "cashback", "add items worth", "unlock free"
    );

    private static final List<String> UI_CHROME_SKIP_KEYWORDS = List.of(
            "add items", "cooking requests", "cutlery", "cutler", "pay using", "google pay",
            "phonepe", "paytm", "popular", "beverages", "desserts", "customize", "customise",
            "veg only", "non-veg"
    );

    private static final List<String> ADDRESS_MARKERS = List.of(
            "ground floor", "floor", "flat no", "deliver to", "delivering to", "delivery at"
    );

    private static final List<String> ADDRESS_CONTEXT_MARKERS = List.of(
            "|", ",", "floor", "road", "street", "apt", "block", "sector", "nagar",
            "hyderabad", "bangalore", "bengaluru", "mumbai", "delhi", "pune", "chennai", "kolkata"
    );

    private static final String VISION_STRUCTURED_EXTRACT_SYSTEM_PROMPT = """
            You extract structured shopping cart JSON from OCR text of Indian delivery app screenshots (Swiggy, Zomato, Zepto, Blinkit, Amazon).
            Return ONLY valid JSON with this exact schema (no prose, no markdown explanation):
            {
              "appName": "Swiggy|Zomato|Zepto|Blinkit|Amazon",
              "merchantName": "string",
              "checkoutTimeLabel": "string",
              "items": [
                { "name": "string", "quantity": 1, "priceInr": 0, "tag": "indulgence-dessert|mindless-snack|sugar-spike|midnight-caffeine|essential-grocery|homestyle-meal|comfort-carb|heavy-meal" }
              ],
              "itemSubtotalInr": 0,
              "feesAndSurgeInr": 0,
              "totalInr": 0
            }
            RULES:
            1. Exclude phone status bar (clock, battery, signal), delivery address, membership/subscription renewal banners (one membership, Renew ₹30, Zomato Gold, Zepto Pass), savings banners (₹264 saved, You saved ₹1,113), UI buttons (+ Add Items, Cooking requests, Cutlery), and upsell carousels (COMPLETE YOUR MEAL, Frequently bought together, Popular / Beverages / Desserts tabs with + add cards).
            2. Use the primary item title (e.g. "Christ Must Duo") as "name", NOT its description/flavor subtitle (e.g. "Merry Plum Waffle, Classic Ti..."). Use the subtitle/merchant only to choose "tag".
            3. For cart items with a quantity stepper like "- 4 +", set quantity to 4.
            4. When a cart item shows both a strikethrough MRP price and a discounted selling price (e.g. ₹1740 and ₹1476), use ONLY the final discounted selling price (₹1476).
            5. Use the bottom Pay button amount (e.g. "Pay ₹1701") as totalInr. If individual fees are not visible/scrolled off-screen, set feesAndSurgeInr = max(0, totalInr - itemSubtotalInr).
            6. Include ONLY items actually in the user's cart.
            """;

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
    private final ObjectMapper objectMapper;

    public SarvamVisionService(
            SarvamAiClient sarvamAiClient,
            CourtService courtService,
            PresetCatalog presetCatalog
    ) {
        this(sarvamAiClient, courtService, presetCatalog, new ObjectMapper());
    }

    @Autowired
    public SarvamVisionService(
            SarvamAiClient sarvamAiClient,
            CourtService courtService,
            PresetCatalog presetCatalog,
            ObjectMapper objectMapper
    ) {
        this.sarvamAiClient = sarvamAiClient;
        this.courtService = courtService;
        this.presetCatalog = presetCatalog;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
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

        ParsedCartDetails parsed = null;
        if (sarvamAiClient != null
                && sarvamAiClient.isLiveEnabled()
                && visionResult.executionMode() == ExecutionMode.LIVE) {
            parsed = tryParseWithLlm(visionResult.extractedText(), effectiveFilename, clientIp)
                    .orElse(null);
        }
        if (parsed == null) {
            parsed = parseReceiptText(visionResult.extractedText(), effectiveFilename);
        }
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

    private Optional<ParsedCartDetails> tryParseWithLlm(String rawOcrText, String filename, String clientIp) {
        if (rawOcrText == null || rawOcrText.isBlank()) {
            return Optional.empty();
        }
        String sanitized = SarvamAiClient.stripVerboseImageCaptions(rawOcrText);
        if (sanitized.isBlank()) {
            sanitized = rawOcrText;
        }
        String compactForLlm = prepareTextForLlm(sanitized);
        int explicitGrandTotal = extractExplicitGrandTotal(sanitized);

        String userPrompt = "Filename: " + (filename == null ? "cart-screenshot.png" : filename)
                + "\n\nOCR Text:\n" + compactForLlm;
        Optional<String> rawJsonOpt = sarvamAiClient.extractStructuredJson(
                null,
                VISION_STRUCTURED_EXTRACT_SYSTEM_PROMPT,
                userPrompt,
                clientIp
        );
        if (rawJsonOpt.isEmpty()) {
            return Optional.empty();
        }
        try {
            String cleaned = stripJsonCodeFence(rawJsonOpt.get());
            JsonNode root = objectMapper.readTree(cleaned);
            String merchantName = root.path("merchantName").asText("").trim();
            int llmTotalInr = root.path("totalInr").asInt(0);
            int totalInr = explicitGrandTotal > 0 ? explicitGrandTotal : llmTotalInr;
            JsonNode itemsNode = root.path("items");
            if (merchantName.isBlank() || totalInr <= 0 || !itemsNode.isArray() || itemsNode.isEmpty()) {
                return Optional.empty();
            }

            List<CartItem> items = new ArrayList<>();
            for (JsonNode itemNode : itemsNode) {
                String name = itemNode.path("name").asText("").trim();
                int qty = Math.max(1, itemNode.path("quantity").asInt(1));
                int price = itemNode.path("priceInr").asInt(0);
                if (name.isBlank() || price <= 0 || price >= 500_000) {
                    continue;
                }
                String rawTag = itemNode.path("tag").asText("").trim();
                String tag = classifyItemTag(name + " " + rawTag);
                if ("heavy-meal".equals(tag)) {
                    String merchantTag = classifyItemTag(merchantName);
                    if (!"heavy-meal".equals(merchantTag)) {
                        tag = merchantTag;
                    }
                }
                items.add(new CartItem(name, qty, price, tag));
            }
            if (items.isEmpty()) {
                return Optional.empty();
            }

            int itemSubtotal = items.stream().mapToInt(CartItem::priceInr).sum();
            if (explicitGrandTotal > 0 && itemSubtotal > explicitGrandTotal) {
                log.warn("Rejecting LLM cart parse because itemSubtotal (₹{}) exceeds explicit Pay total (₹{}); using deterministic parser",
                        itemSubtotal, explicitGrandTotal);
                return Optional.empty();
            }

            String appName = root.path("appName").asText("").trim();
            if (appName.isBlank()) {
                appName = detectAppName(sanitized, filename);
            }
            String checkoutTime = root.path("checkoutTimeLabel").asText("").trim();
            if (checkoutTime.isBlank() || STATUS_CLOCK_PATTERN.matcher(checkoutTime).matches()) {
                checkoutTime = detectCheckoutTime(sanitized);
            }

            int feesInr = Math.max(0, totalInr - itemSubtotal);
            int finalTotal = Math.max(totalInr, itemSubtotal);
            if (finalTotal > itemSubtotal && feesInr == 0) {
                feesInr = finalTotal - itemSubtotal;
            }
            double lazinessTaxPct = itemSubtotal > 0
                    ? Math.round((feesInr * 1000.0) / itemSubtotal) / 10.0
                    : 0.0;

            return Optional.of(new ParsedCartDetails(
                    appName,
                    merchantName,
                    checkoutTime,
                    itemSubtotal,
                    feesInr,
                    finalTotal,
                    lazinessTaxPct,
                    List.copyOf(items)
            ));
        } catch (Exception ex) {
            log.warn("Failed to parse LLM-extracted cart JSON ({}); falling back to deterministic parser", ex.getMessage());
            return Optional.empty();
        }
    }

    private String prepareTextForLlm(String sanitizedText) {
        List<String> lines = sanitizedText.lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty())
                .toList();
        List<String> kept = new ArrayList<>();
        boolean inUpsellSection = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String lower = line.toLowerCase(Locale.ROOT);
            if (containsAny(lower, UPSELL_SECTION_KEYWORDS)) {
                inUpsellSection = true;
                continue;
            }
            boolean isGrandTotalLine = containsAny(lower, GRAND_TOTAL_KEYWORDS) || PAY_BUTTON_PATTERN.matcher(line).find();
            boolean isSubtotalLine = lower.contains("item total") || lower.contains("subtotal") || lower.contains("sub total");
            boolean isFeeLine = containsAny(lower, FEE_KEYWORDS);
            if (inUpsellSection && !(isGrandTotalLine || isSubtotalLine || isFeeLine)) {
                continue;
            }
            kept.add(line);
            if ((isGrandTotalLine || isSubtotalLine || isFeeLine)
                    && extractLastPrice(line) == null
                    && i + 1 < lines.size()
                    && extractStandalonePrice(lines.get(i + 1)) != null) {
                kept.add(lines.get(++i));
            }
        }
        return String.join("\n", kept).trim();
    }

    private static int extractExplicitGrandTotal(String sanitizedText) {
        int explicitGrandTotal = 0;
        List<String> lines = sanitizedText.lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty())
                .toList();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String lower = line.toLowerCase(Locale.ROOT);
            boolean isGrandTotalLine = containsAny(lower, GRAND_TOTAL_KEYWORDS) || PAY_BUTTON_PATTERN.matcher(line).find();
            if (!isGrandTotalLine) {
                continue;
            }
            Integer amount = extractLastPrice(line);
            if (amount == null && i + 1 < lines.size()) {
                amount = extractStandalonePrice(lines.get(i + 1));
            }
            if (amount != null && amount > 0) {
                explicitGrandTotal = amount;
            }
        }
        return explicitGrandTotal;
    }

    private static String stripJsonCodeFence(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline >= 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            int lastFence = trimmed.lastIndexOf("```");
            if (lastFence >= 0) {
                trimmed = trimmed.substring(0, lastFence);
            }
            trimmed = trimmed.trim();
        }
        int startBrace = trimmed.indexOf('{');
        int endBrace = trimmed.lastIndexOf('}');
        if (startBrace >= 0 && endBrace > startBrace) {
            return trimmed.substring(startBrace, endBrace + 1);
        }
        return trimmed;
    }

    /**
     * Converts raw Sarvam Vision OCR text from any Indian delivery/quick-commerce cart screenshot
     * into structured cart items, fees, grand total, and detected app/merchant metadata.
     */
    public ParsedCartDetails parseReceiptText(String rawText, String filename) {
        String raw = rawText == null ? "" : rawText;
        String stripped = SarvamAiClient.stripVerboseImageCaptions(raw);
        String text = stripped.isBlank() ? raw : stripped;
        List<String> lines = text.lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .toList();

        String appName = detectAppName(text, filename);
        String checkoutTime = detectCheckoutTime(text, lines);
        int merchantLineIndex = detectMerchantLineIndex(lines, appName);
        String merchantName = merchantLineIndex >= 0
                ? lines.get(merchantLineIndex)
                : defaultMerchantName(appName);

        List<CartItem> items = new ArrayList<>();
        int feesTotal = 0;
        int explicitGrandTotal = 0;
        int explicitItemSubtotal = 0;

        boolean inUpsellSection = false;
        String pendingItemName = null;
        String pendingItemSubtitle = null;
        int pendingQty = 1;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String lower = line.toLowerCase(Locale.ROOT);

            // Detect upsell / cross-sell / footer savings sections that must not pollute cart items
            if (containsAny(lower, UPSELL_SECTION_KEYWORDS)) {
                inUpsellSection = true;
                pendingItemName = null;
                pendingItemSubtitle = null;
                pendingQty = 1;
                continue;
            }

            // Always inspect grand total, subtotal, and fee lines (even after an upsell section)
            Integer inlinePrice = extractLastPrice(line);
            boolean isGrandTotalLine = containsAny(lower, GRAND_TOTAL_KEYWORDS) || PAY_BUTTON_PATTERN.matcher(line).find();
            boolean isSubtotalLine = lower.contains("item total") || lower.contains("subtotal") || lower.contains("sub total");
            boolean isFeeLine = containsAny(lower, FEE_KEYWORDS);

            if (isGrandTotalLine || isSubtotalLine || isFeeLine) {
                Integer amount = inlinePrice;
                if (amount == null && i + 1 < lines.size()) {
                    Integer nextStandalone = extractStandalonePrice(lines.get(i + 1));
                    if (nextStandalone != null) {
                        amount = nextStandalone;
                        i++;
                    }
                }
                pendingItemName = null;
                pendingItemSubtitle = null;
                pendingQty = 1;
                if (amount != null && amount > 0) {
                    if (isGrandTotalLine) {
                        explicitGrandTotal = amount;
                    } else if (isSubtotalLine) {
                        explicitItemSubtotal = amount;
                    } else {
                        feesTotal += amount;
                    }
                }
                continue;
            }

            // Skip promo/membership banners (and consume any immediately following standalone price like Renew -> ₹30)
            if (containsAny(lower, PROMO_SKIP_KEYWORDS) || containsAny(lower, SUMMARY_SKIP_KEYWORDS)) {
                pendingItemName = null;
                pendingItemSubtitle = null;
                pendingQty = 1;
                if (inlinePrice == null && i + 1 < lines.size() && extractStandalonePrice(lines.get(i + 1)) != null) {
                    i++;
                }
                continue;
            }

            // Skip UI chrome buttons, tabs, payment method labels
            if (isUiChromeLine(lower)) {
                pendingItemName = null;
                pendingItemSubtitle = null;
                pendingQty = 1;
                continue;
            }

            // Skip phone status bar, pure small numbers, address lines, and the merchant header line itself
            if (i == merchantLineIndex || isAppHeaderOnly(line, appName)
                    || isStatusBarLine(line) || isAddressLine(line)) {
                continue;
            }

            // Never add cart items inside upsell / recommendation carousels
            if (inUpsellSection) {
                continue;
            }

            // Standalone quantity stepper line (e.g. "- 4 +") attaches to the pending item
            Matcher standaloneStepper = STEPPER_QTY_STANDALONE_PATTERN.matcher(line);
            if (standaloneStepper.matches()) {
                pendingQty = parsePositiveInt(standaloneStepper.group(1), pendingQty);
                continue;
            }

            // Standalone price line (e.g. "₹1740" followed by discounted "₹1476")
            Integer standalonePrice = extractStandalonePrice(line);
            if (standalonePrice != null && standalonePrice > 0) {
                int effectivePrice = standalonePrice;
                while (i + 1 < lines.size()) {
                    Integer nextPrice = extractStandalonePrice(lines.get(i + 1));
                    if (nextPrice != null && nextPrice > 0) {
                        effectivePrice = nextPrice;
                        i++;
                    } else {
                        break;
                    }
                }
                if (pendingItemName != null) {
                    items.add(buildCartItem(pendingItemName, pendingItemSubtitle, pendingQty, effectivePrice, merchantName));
                    pendingItemName = null;
                    pendingItemSubtitle = null;
                    pendingQty = 1;
                }
                continue;
            }

            // Line containing an inline price
            if (inlinePrice != null && inlinePrice > 0) {
                int effectivePrice = inlinePrice;
                // Handle case where a discounted price sits immediately on the next line
                while (i + 1 < lines.size()) {
                    Integer nextPrice = extractStandalonePrice(lines.get(i + 1));
                    if (nextPrice != null && nextPrice > 0) {
                        effectivePrice = nextPrice;
                        i++;
                    } else {
                        break;
                    }
                }

                String cleanedName = stripTrailingPrice(line);
                int inlineQty = pendingQty;
                Matcher inlineStepper = STEPPER_QTY_INLINE_PATTERN.matcher(cleanedName);
                if (inlineStepper.find()) {
                    inlineQty = parsePositiveInt(inlineStepper.group(1), inlineQty);
                    cleanedName = inlineStepper.replaceAll(" ");
                }
                cleanedName = cleanedName.replaceAll("[|•·]+", " ").replaceAll("\\s{2,}", " ").trim();

                if (hasAtLeastTwoLetters(cleanedName) && !isAppHeaderOnly(cleanedName, appName)) {
                    items.add(buildCartItem(cleanedName, null, inlineQty, effectivePrice, merchantName));
                    pendingItemName = null;
                    pendingItemSubtitle = null;
                    pendingQty = 1;
                } else if (pendingItemName != null) {
                    items.add(buildCartItem(pendingItemName, pendingItemSubtitle, inlineQty, effectivePrice, merchantName));
                    pendingItemName = null;
                    pendingItemSubtitle = null;
                    pendingQty = 1;
                }
                continue;
            }

            // Plain text line: buffer as potential item name or subtitle/description
            if (pendingItemName == null) {
                pendingItemName = line;
                pendingQty = 1;
            } else if (pendingItemSubtitle == null) {
                pendingItemSubtitle = line;
            }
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

    private CartItem buildCartItem(
            String rawName,
            String subtitle,
            int initialQty,
            int priceInr,
            String merchantName
    ) {
        String cleanedName = rawName.replaceAll("[|•·]+", " ").replaceAll("\\s{2,}", " ").trim();
        int quantity = Math.max(1, initialQty);

        Matcher suffixQty = QTY_SUFFIX_PATTERN.matcher(cleanedName);
        Matcher prefixQty = QTY_PREFIX_PATTERN.matcher(cleanedName);
        if (suffixQty.matches()) {
            cleanedName = suffixQty.group(1).trim();
            quantity = parsePositiveInt(suffixQty.group(2), quantity);
        } else if (prefixQty.matches()) {
            quantity = parsePositiveInt(prefixQty.group(1), quantity);
            cleanedName = prefixQty.group(2).trim();
        }

        String tagSource = (subtitle != null && !subtitle.isBlank())
                ? cleanedName + " " + subtitle
                : cleanedName;
        String tag = classifyItemTag(tagSource);
        if ("heavy-meal".equals(tag) && merchantName != null && !merchantName.isBlank()) {
            String merchantTag = classifyItemTag(merchantName);
            if (!"heavy-meal".equals(merchantTag)) {
                tag = merchantTag;
            }
        }
        return new CartItem(cleanedName, quantity, priceInr, tag);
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
        if (combined.contains("swiggy") || combined.contains("one membership")
                || combined.contains("swiggy one") || combined.contains("savings corner")
                || combined.contains("complete your meal")) return "Swiggy";
        if (combined.contains("zomato") || combined.contains("zomato gold")
                || combined.contains("gold membership")) return "Zomato";
        if (combined.contains("zepto") || combined.contains("zepto pass")
                || combined.contains("super saver")) return "Zepto";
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
        List<String> lines = text == null ? List.of() : text.lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty())
                .toList();
        return detectCheckoutTime(text, lines);
    }

    private static String detectCheckoutTime(String text, List<String> lines) {
        if (text != null) {
            Matcher m = TIME_PATTERN.matcher(text);
            if (m.find()) {
                return m.group(1) + ":" + m.group(2) + " " + m.group(3).toUpperCase(Locale.ROOT);
            }
        }
        for (int i = 0; i < Math.min(lines.size(), 3); i++) {
            Matcher clock = STATUS_CLOCK_PATTERN.matcher(lines.get(i));
            if (clock.matches()) {
                int hour24 = Integer.parseInt(clock.group(1));
                String minute = clock.group(2);
                String period = hour24 >= 12 ? "PM" : "AM";
                int hour12 = hour24 % 12;
                if (hour12 == 0) {
                    hour12 = 12;
                }
                return hour12 + ":" + minute + " " + period;
            }
        }
        return ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
                .format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH));
    }

    private static int detectMerchantLineIndex(List<String> lines, String appName) {
        for (int i = 0; i < Math.min(lines.size(), 10); i++) {
            String line = lines.get(i);
            String lower = line.toLowerCase(Locale.ROOT);
            if (isAppHeaderOnly(line, appName) || isStatusBarLine(line)
                    || isAddressLine(line) || isUiChromeLine(lower)) {
                continue;
            }
            if (extractLastPrice(line) != null
                    || containsAny(lower, PROMO_SKIP_KEYWORDS)
                    || containsAny(lower, SUMMARY_SKIP_KEYWORDS)
                    || containsAny(lower, UPSELL_SECTION_KEYWORDS)
                    || containsAny(lower, FEE_KEYWORDS)
                    || containsAny(lower, GRAND_TOTAL_KEYWORDS)) {
                continue;
            }
            if (line.length() >= 3 && line.length() <= 72 && hasAtLeastTwoLetters(line)) {
                return i;
            }
        }
        return -1;
    }

    private static String defaultMerchantName(String appName) {
        String lowerApp = appName.toLowerCase(Locale.ROOT);
        if (lowerApp.contains("zepto")) return "Zepto Superstore";
        if (lowerApp.contains("blinkit")) return "Blinkit Express Store";
        if (lowerApp.contains("amazon")) return "Amazon Fresh Cart";
        if (lowerApp.contains("zomato")) return "Zomato Restaurant";
        return appName + " Kitchen";
    }

    private static boolean isStatusBarLine(String line) {
        String trimmed = line.trim();
        return STATUS_CLOCK_PATTERN.matcher(trimmed).matches()
                || PURE_SMALL_NUMBER_PATTERN.matcher(trimmed).matches()
                || PUNCTUATION_ONLY_PATTERN.matcher(trimmed).matches()
                || CARRIER_TOKEN_PATTERN.matcher(trimmed).matches()
                || TIME_PATTERN.matcher(trimmed).matches();
    }

    private static boolean isAddressLine(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.contains("|") || containsAny(lower, ADDRESS_MARKERS)) {
            return true;
        }
        if (lower.startsWith("home ") || lower.startsWith("work ") || lower.startsWith("office ")) {
            return containsAny(lower, ADDRESS_CONTEXT_MARKERS);
        }
        return false;
    }

    private static boolean isUiChromeLine(String lower) {
        String cleaned = lower.replaceAll("^[^a-z0-9]+|[^a-z0-9]+$", "").trim();
        if (cleaned.isEmpty()) {
            return true;
        }
        if (containsAny(lower, UI_CHROME_SKIP_KEYWORDS)) {
            return true;
        }
        return false;
    }

    private static boolean hasAtLeastTwoLetters(String text) {
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                letters++;
                if (letters >= 2) {
                    return true;
                }
            }
        }
        return false;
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

    public static String classifyItemTag(String itemName) {
        String lower = itemName == null ? "" : itemName.toLowerCase(Locale.ROOT);
        if (containsAnyWord(lower, DESSERT_KEYWORDS)) return "indulgence-dessert";
        if (containsAnyWord(lower, CAFFEINE_KEYWORDS)) return "midnight-caffeine";
        if (containsAnyWord(lower, SUGAR_DRINK_KEYWORDS)) return "sugar-spike";
        if (containsAnyWord(lower, SNACK_KEYWORDS)) return "mindless-snack";
        if (containsAnyWord(lower, ESSENTIAL_GROCERY_KEYWORDS)) return "essential-grocery";
        if (containsAnyWord(lower, HOMESTYLE_MEAL_KEYWORDS)) return "homestyle-meal";
        if (containsAnyWord(lower, COMFORT_CARB_KEYWORDS)) return "comfort-carb";
        return "heavy-meal";
    }

    private static boolean containsAnyWord(String haystack, List<String> needles) {
        for (String needle : needles) {
            Pattern pattern = Pattern.compile("(?i)(?<![a-zA-Z])" + Pattern.quote(needle) + "(?![a-zA-Z])");
            if (pattern.matcher(haystack).find()) {
                return true;
            }
        }
        return false;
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
