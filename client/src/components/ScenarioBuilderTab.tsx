import { useState } from 'react';
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  Camera,
  CheckCircle2,
  Loader2,
  Minus,
  Plus,
  Receipt,
  Sliders,
  Sparkles,
  Trash2,
  Upload,
} from 'lucide-react';
import { parseCartScreenshot } from '../api';
import type {
  CartItem,
  CrossAppEvidence,
  ScenarioPreset,
  VisionCartParseResponse,
} from '../types';

interface ScenarioBuilderTabProps {
  presets: ScenarioPreset[];
  selectedPresetId: string;
  isCustomActive: boolean;
  initialCustomBase: ScenarioPreset;
  onSelectPresetAndSimulate: (preset: ScenarioPreset) => void;
  onApplyCustomScenario: (customScenario: ScenarioPreset) => void;
}

const SCENARIO_HINTS: Record<string, { tag: string; color: string }> = {
  'swiggy-midnight-craving': {
    tag: 'Perjury Caught + ₹89 Choco Lava',
    color: 'text-rose-700 bg-rose-50 border-rose-200',
  },
  'zomato-office-stress-binge': {
    tag: 'Fitbit Daily Goal Stress Reset',
    color: 'text-sky-700 bg-sky-50 border-sky-200',
  },
  'zepto-late-night-snacks': {
    tag: 'Plea Deal Junk Trim (-₹370)',
    color: 'text-amber-800 bg-amber-50 border-amber-200',
  },
  'swiggy-legit-party-pass': {
    tag: 'Low Craving / 1-Week Golden Cheat Pass',
    color: 'text-indigo-700 bg-indigo-50 border-indigo-200',
  },
  'zomato-genuine-thali': {
    tag: '<30% Low Craving • Instant Pay Button',
    color: 'text-emerald-700 bg-emerald-50 border-emerald-200',
  },
};

const SAMPLE_ZEPTO_RECEIPT: CrossAppEvidence = {
  sourceApp: 'Zepto',
  timeAgoLabel: '18 hours ago',
  summary: 'Fresh grocery stock delivered',
  amountInr: 340,
  items: ['Farm Eggs (6)', 'Whole Wheat Bread', 'Amul Milk'],
};

const SAMPLE_ZOMATO_RECEIPT: CrossAppEvidence = {
  sourceApp: 'Zomato',
  timeAgoLabel: '4 hours ago',
  summary: 'Earlier full meal delivered today',
  amountInr: 310,
  items: ['Paneer Rice Bowl', 'Masala Chaas'],
};

const IMPULSE_COMFORT_TAGS = new Set([
  'indulgence-dessert',
  'mindless-snack',
  'sugar-spike',
  'midnight-caffeine',
  'comfort-carb',
  'group-share',
  'padding',
  'impulse-addon',
]);

const HEALTHY_ESSENTIAL_TAGS = new Set([
  'essential-grocery',
  'clean-meal',
  'homestyle-meal',
  'healthy-meal',
]);

function itemBadgeInfo(tag?: string): { label: string; classes: string } {
  const lower = (tag ?? '').toLowerCase();
  if (IMPULSE_COMFORT_TAGS.has(lower)) {
    return {
      label: 'Impulse / Comfort Add-on',
      classes: 'bg-amber-50 text-amber-800 border border-amber-200',
    };
  }
  if (HEALTHY_ESSENTIAL_TAGS.has(lower)) {
    return {
      label: 'Healthy / Essential',
      classes: 'bg-emerald-50 text-emerald-700 border border-emerald-200',
    };
  }
  return {
    label: 'Regular Meal',
    classes: 'bg-slate-100 text-slate-700 border border-slate-200',
  };
}

export function ScenarioBuilderTab({
  presets,
  selectedPresetId,
  isCustomActive,
  initialCustomBase,
  onSelectPresetAndSimulate,
  onApplyCustomScenario,
}: ScenarioBuilderTabProps) {
  const baseZeptoReceipt = initialCustomBase.crossAppEvidence.find((e) => {
    const app = e.sourceApp.toLowerCase();
    return app.includes('zepto') || app.includes('blinkit') || app.includes('instamart');
  });
  const baseMealReceipt = initialCustomBase.crossAppEvidence.find((e) => {
    const app = e.sourceApp.toLowerCase();
    return app.includes('zomato') || app.includes('swiggy');
  });
  const effectiveZeptoReceipt = baseZeptoReceipt ?? SAMPLE_ZEPTO_RECEIPT;
  const effectiveMealReceipt = baseMealReceipt ?? SAMPLE_ZOMATO_RECEIPT;

  const [appName, setAppName] = useState<'Swiggy' | 'Zomato' | 'Zepto'>(
    initialCustomBase.appName.toLowerCase().includes('zomato')
      ? 'Zomato'
      : initialCustomBase.appName.toLowerCase().includes('zepto')
      ? 'Zepto'
      : 'Swiggy'
  );
  const [merchantName, setMerchantName] = useState(initialCustomBase.merchantName);
  const [checkoutTimeLabel, setCheckoutTimeLabel] = useState(initialCustomBase.checkoutTimeLabel);
  const [feesAndSurgeInr, setFeesAndSurgeInr] = useState(initialCustomBase.feesAndSurgeInr);
  const [items, setItems] = useState<CartItem[]>(initialCustomBase.items);

  const [sleepHours, setSleepHours] = useState(initialCustomBase.fitbit.sleepHours);
  const [hrvStressScore, setHrvStressScore] = useState(initialCustomBase.fitbit.hrvStressScore);
  const [stepsToday, setStepsToday] = useState(initialCustomBase.fitbit.stepsToday);

  const [includeZeptoGroceries, setIncludeZeptoGroceries] = useState(Boolean(baseZeptoReceipt));
  const [includeEarlierMeal, setIncludeEarlierMeal] = useState(Boolean(baseMealReceipt));

  const [newItemName, setNewItemName] = useState('');
  const [newItemPrice, setNewItemPrice] = useState('120');
  const [newItemTag, setNewItemTag] = useState<'heavy-meal' | 'homestyle-meal' | 'indulgence-dessert'>('heavy-meal');

  const [isScanningVision, setIsScanningVision] = useState(false);
  const [visionError, setVisionError] = useState<string | null>(null);
  const [visionResult, setVisionResult] = useState<VisionCartParseResponse | null>(null);

  // priceInr is already the line total (matching PresetCatalog and MockDeliveryApp)
  const itemSubtotal = items.reduce((sum, item) => sum + item.priceInr, 0);
  const computedTotal = itemSubtotal + Math.max(0, feesAndSurgeInr);

  const handleVisionUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setIsScanningVision(true);
    setVisionError(null);
    setVisionResult(null);
    try {
      const parsed = await parseCartScreenshot(file, {
        language: 'en-IN',
        sleepHours,
        hrvStressScore,
        stepsToday,
      });
      setVisionResult(parsed);
      const detectedApp = (parsed.detectedAppName ?? '').toLowerCase();
      const parsedApp = detectedApp.includes('zomato')
        ? 'Zomato'
        : detectedApp.includes('zepto') || detectedApp.includes('blinkit')
        ? 'Zepto'
        : 'Swiggy';
      setAppName(parsedApp);
      setMerchantName(parsed.merchantName ?? '');
      setCheckoutTimeLabel(parsed.checkoutTimeLabel ?? '');
      setFeesAndSurgeInr(typeof parsed.feesAndSurgeInr === 'number' ? parsed.feesAndSurgeInr : 0);
      if (Array.isArray(parsed.items) && parsed.items.length > 0) {
        setItems(parsed.items);
      }
    } catch (err) {
      setVisionError(err instanceof Error ? err.message : 'Sarvam Vision OCR failed');
    } finally {
      setIsScanningVision(false);
      e.target.value = '';
    }
  };

  const handleAddItem = () => {
    const trimmed = newItemName.trim();
    const price = Math.max(10, Number(newItemPrice) || 100);
    if (!trimmed) return;
    setItems((prev) => [
      ...prev,
      {
        name: trimmed,
        quantity: 1,
        priceInr: price,
        tag: newItemTag,
      },
    ]);
    setNewItemName('');
    setNewItemPrice('90');
  };

  const handleRemoveItem = (idx: number) => {
    if (items.length <= 1) return;
    setItems((prev) => prev.filter((_, i) => i !== idx));
  };

  const handleAdjustItemQuantity = (idx: number, delta: number) => {
    setItems((prev) =>
      prev.map((item, i) => {
        if (i !== idx) return item;
        const currentQty = Math.max(1, item.quantity);
        const nextQty = Math.max(1, currentQty + delta);
        if (nextQty === currentQty) return item;
        const nextPrice = Math.max(1, Math.round((item.priceInr * nextQty) / currentQty));
        return { ...item, quantity: nextQty, priceInr: nextPrice };
      })
    );
  };

  const loadLowCravingSample = () => {
    setAppName('Zomato');
    setMerchantName('Ghar Ka Swad — Homestyle Kitchen');
    setCheckoutTimeLabel('8:35 PM');
    setFeesAndSurgeInr(20);
    setItems([
      {
        name: 'Homestyle Dal-Phulka Meal',
        quantity: 1,
        priceInr: 175,
        tag: 'homestyle-meal',
      },
    ]);
    setSleepHours(7.5);
    setHrvStressScore(36);
    setStepsToday(7800);
    setIncludeZeptoGroceries(false);
    setIncludeEarlierMeal(false);
  };

  const loadHighImpulseSample = () => {
    setAppName('Swiggy');
    setMerchantName('Midnight Biryani & Dessert Co.');
    setCheckoutTimeLabel('12:48 AM');
    setFeesAndSurgeInr(135);
    setItems([
      {
        name: 'Double Masala Biryani',
        quantity: 1,
        priceInr: 360,
        tag: 'heavy-meal',
      },
      {
        name: 'Hot Choco Lava Cake',
        quantity: 1,
        priceInr: 95,
        tag: 'indulgence-dessert',
      },
    ]);
    setSleepHours(4.5);
    setHrvStressScore(87);
    setStepsToday(1350);
    setIncludeZeptoGroceries(true);
    setIncludeEarlierMeal(true);
  };

  const handleApplyCustom = () => {
    const customEvidence: CrossAppEvidence[] = [];
    if (includeZeptoGroceries) customEvidence.push(effectiveZeptoReceipt);
    if (includeEarlierMeal) customEvidence.push(effectiveMealReceipt);

    const basePresetId =
      computedTotal <= 240 && customEvidence.length === 0
        ? 'zomato-genuine-thali'
        : appName === 'Zepto'
        ? 'zepto-late-night-snacks'
        : appName === 'Zomato'
        ? 'zomato-office-stress-binge'
        : 'swiggy-midnight-craving';

    const customPreset: ScenarioPreset = {
      id: basePresetId,
      title: 'Custom Test Scenario',
      subtitle: `Custom ${appName} cart • ${sleepHours.toFixed(1)}h sleep • ${hrvStressScore}/100 stress`,
      appName,
      merchantName: merchantName.trim() || `${appName} Kitchen`,
      checkoutTimeLabel: checkoutTimeLabel.trim() || '10:30 PM',
      itemSubtotalInr: itemSubtotal,
      feesAndSurgeInr: Math.max(0, feesAndSurgeInr),
      totalInr: computedTotal,
      healthierLocalAlternativeInr: Math.min(120, Math.max(50, Math.round(computedTotal * 0.3))),
      suggestedAlternativeLabel: 'Quick local meal or home kitchen prep',
      cheatPassEligible: true,
      items,
      fitbit: {
        sleepHours,
        hrvStressScore,
        stepsToday,
        restingHeartRateBpm: hrvStressScore >= 70 ? 82 : 64,
        burnoutBanner:
          hrvStressScore >= 70 || sleepHours < 5.5
            ? 'High fatigue / cortisol spike detected'
            : 'Balanced recovery & activity',
      },
      crossAppEvidence: customEvidence,
      defaultProsecutorOpening: `Custom checkout intercepted on ${appName} for ₹${computedTotal}!`,
    };

    onApplyCustomScenario(customPreset);
  };

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      {/* LEFT COLUMN (5 cols): Ready-Made Ecosystem Presets */}
      <section className="lg:col-span-5 bg-white border border-slate-200 rounded-2xl p-5 shadow-xs space-y-4">
        <div>
          <h2 className="font-extrabold text-base text-slate-900 flex items-center gap-2">
            <Sparkles className="w-4 h-4 text-indigo-600" />
            Ready-Made Presets
          </h2>
          <p className="text-xs text-slate-500 mt-0.5">
            Pick a curated Swiggy, Zomato, or Zepto scenario to load directly into the Simulator
          </p>
        </div>

        <div className="space-y-2.5">
          {presets.map((preset) => {
            const isSelected = !isCustomActive && preset.id === selectedPresetId;
            const hint = SCENARIO_HINTS[preset.id];
            return (
              <button
                key={preset.id}
                type="button"
                onClick={() => onSelectPresetAndSimulate(preset)}
                className={`w-full p-3.5 rounded-xl border text-left space-y-1.5 transition cursor-pointer ${
                  isSelected
                    ? 'border-indigo-500 bg-indigo-50/50 shadow-2xs'
                    : 'border-slate-200 bg-white hover:border-indigo-300 hover:bg-slate-50/70'
                }`}
              >
                <div className="flex items-center justify-between gap-2 text-xs">
                  <span className="font-bold text-slate-900 truncate">
                    {preset.appName} • {preset.title}
                  </span>
                  <span className="font-mono font-extrabold text-slate-900 shrink-0">
                    ₹{preset.totalInr}
                  </span>
                </div>
                <p className="text-[11px] text-slate-500 leading-snug">{preset.subtitle}</p>
                <div className="flex items-center justify-between pt-1">
                  {hint ? (
                    <span
                      className={`text-[10px] font-semibold px-2 py-0.5 rounded-md border ${hint.color}`}
                    >
                      {hint.tag}
                    </span>
                  ) : (
                    <span />
                  )}
                  <span className="text-[11px] font-bold text-indigo-600 flex items-center gap-1">
                    Load <ArrowRight className="w-3 h-3" />
                  </span>
                </div>
              </button>
            );
          })}
        </div>
      </section>

      {/* RIGHT COLUMN (7 cols): Set Your Own Custom Data for Testing */}
      <section className="lg:col-span-7 bg-white border border-slate-200 rounded-2xl p-5 shadow-xs space-y-5">
        <div className="flex flex-wrap items-start justify-between gap-3 pb-3 border-b border-slate-100">
          <div>
            <h2 className="font-extrabold text-base text-slate-900 flex items-center gap-2">
              <Sliders className="w-4 h-4 text-indigo-600" />
              Set Your Own Custom Data for Testing
            </h2>
            <p className="text-xs text-slate-500 mt-0.5">
              Customize cart items, fees, Fitbit biometrics &amp; past receipts—sent live to{' '}
              <code className="font-mono text-slate-700">POST /api/court/intercept</code>
            </p>
          </div>

          <div className="flex flex-wrap gap-1.5">
            <button
              type="button"
              onClick={loadLowCravingSample}
              className="px-2.5 py-1 rounded-lg border border-emerald-200 bg-emerald-50 hover:bg-emerald-100 text-emerald-800 text-[11px] font-semibold transition cursor-pointer"
            >
              Fill &lt;30% Low-Craving Sample
            </button>
            <button
              type="button"
              onClick={loadHighImpulseSample}
              className="px-2.5 py-1 rounded-lg border border-rose-200 bg-rose-50 hover:bg-rose-100 text-rose-800 text-[11px] font-semibold transition cursor-pointer"
            >
              Fill Midnight Binge Sample
            </button>
          </div>
        </div>

        {/* 0. Sarvam Vision Cart Screenshot Upload (POST /api/vision/parse-cart) */}
        <div className="p-4 rounded-2xl bg-indigo-50/60 border border-indigo-200 space-y-2.5 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <div className="font-bold text-indigo-950 flex items-center gap-1.5">
                <Camera className="w-4 h-4 text-indigo-600" />
                Sarvam Vision — Upload Real Cart Screenshot (OCR)
              </div>
              <p className="text-[11px] text-indigo-900/75 mt-0.5">
                Upload a Swiggy, Zomato, Zepto, or Amazon cart screenshot (PNG/JPG/WEBP/PDF) to
                parse items &amp; fees and immediately load into the Virtual Phone.
              </p>
            </div>
            <label
              htmlFor="vision-screenshot-upload"
              className={`px-3.5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white font-bold flex items-center gap-1.5 shadow-xs transition cursor-pointer shrink-0 ${
                isScanningVision ? 'opacity-60 pointer-events-none' : ''
              }`}
            >
              {isScanningVision ? (
                <>
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  Parsing via Sarvam Vision...
                </>
              ) : (
                <>
                  <Upload className="w-3.5 h-3.5" />
                  Upload Cart Screenshot
                </>
              )}
              <input
                id="vision-screenshot-upload"
                name="screenshotFile"
                type="file"
                accept=".png,.jpg,.jpeg,.webp,.pdf"
                disabled={isScanningVision}
                onChange={(e) => void handleVisionUpload(e)}
                className="sr-only"
              />
            </label>
          </div>

          {visionError && (
            <div className="p-3 rounded-xl bg-rose-50 border border-rose-300 text-[11px] text-rose-800 flex items-start gap-2">
              <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
              <div className="space-y-0.5 min-w-0">
                <div className="font-bold text-rose-900">
                  Sarvam Vision OCR failed (no dummy data substituted)
                </div>
                <div className="whitespace-pre-wrap break-words font-mono text-[10px]">
                  {visionError}
                </div>
              </div>
            </div>
          )}

          {visionResult && (() => {
            const visionInfo = visionResult.vision;
            const visionMode = visionInfo?.executionMode ?? 'FALLBACK';
            const visionStatus = visionInfo?.jobStatus ?? visionInfo?.status ?? '';
            const parsedItems = Array.isArray(visionResult.items) ? visionResult.items : [];
            return (
              <div className="space-y-2">
                {visionMode === 'FALLBACK' && (
                  <div className="p-2.5 rounded-xl bg-amber-50 border border-amber-300 text-[11px] text-amber-900 flex items-start gap-2">
                    <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                    <div className="space-y-0.5">
                      <div className="font-bold">
                        Live Sarvam Vision OCR was not used (showing fallback sample data)
                      </div>
                      <div className="text-amber-800/90">
                        {visionStatus.toLowerCase().startsWith('fallback:')
                          ? visionStatus
                          : 'SARVAM_API_KEY is unset or live mode is disabled, so offline demo fallback OCR was returned.'}
                      </div>
                    </div>
                  </div>
                )}

                <div className="p-3 rounded-xl bg-white border border-indigo-200 space-y-2 text-[11px]">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-slate-700">
                      <strong className="text-indigo-700">Vision Parsed:</strong>{' '}
                      {visionResult.detectedAppName ?? 'Unknown'} •{' '}
                      {visionResult.merchantName ?? 'Unknown'} ({parsedItems.length} item
                      {parsedItems.length === 1 ? '' : 's'}, ₹{visionResult.itemSubtotalInr ?? 0} +
                      ₹{visionResult.feesAndSurgeInr ?? 0} fees ={' '}
                      <strong>₹{visionResult.totalInr ?? 0}</strong>,{' '}
                      {visionResult.lazinessTaxPercent ?? 0}% fees)
                    </span>
                    <span
                      className={`font-mono text-[10px] px-2 py-0.5 rounded border ${
                        visionMode === 'LIVE'
                          ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                          : 'bg-amber-50 text-amber-800 border-amber-200'
                      }`}
                    >
                      {visionInfo?.model ?? 'sarvam-vision'} • {visionMode} (
                      {visionInfo?.latencyMs ?? 0}ms)
                    </span>
                  </div>

                  <details className="rounded-lg bg-slate-50 border border-slate-200 px-2.5 py-1.5">
                    <summary className="cursor-pointer font-semibold text-slate-600 select-none">
                      View raw extracted OCR text
                    </summary>
                    <pre className="mt-1.5 max-h-40 overflow-auto whitespace-pre-wrap font-mono text-[10px] text-slate-700">
                      {visionInfo?.extractedText || '(empty)'}
                    </pre>
                  </details>

                  <div className="flex justify-end pt-0.5">
                    <button
                      type="button"
                      onClick={handleApplyCustom}
                      className="px-3.5 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white font-bold text-[11px] flex items-center gap-1.5 transition cursor-pointer"
                    >
                      <span>Load Parsed Cart into Simulator</span>
                      <ArrowRight className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>
              </div>
            );
          })()}
        </div>

        {/* 1. App, Merchant, Checkout Time & Fees */}
        <div className="grid grid-cols-1 sm:grid-cols-4 gap-3 text-xs">
          <label htmlFor="custom-app-name" className="space-y-1">
            <span className="font-semibold text-slate-700">Delivery App</span>
            <select
              id="custom-app-name"
              name="appName"
              value={appName}
              onChange={(e) => setAppName(e.target.value as 'Swiggy' | 'Zomato' | 'Zepto')}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 bg-white text-slate-900 focus:outline-none focus:border-indigo-500"
            >
              <option value="Swiggy">Swiggy</option>
              <option value="Zomato">Zomato</option>
              <option value="Zepto">Zepto</option>
            </select>
          </label>

          <label htmlFor="custom-merchant-name" className="space-y-1 sm:col-span-2">
            <span className="font-semibold text-slate-700">Restaurant / Dark Store</span>
            <input
              id="custom-merchant-name"
              name="merchantName"
              type="text"
              value={merchantName}
              onChange={(e) => setMerchantName(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 bg-white text-slate-900 focus:outline-none focus:border-indigo-500"
              placeholder="e.g. Meghana Foods"
            />
          </label>

          <label htmlFor="custom-checkout-time" className="space-y-1">
            <span className="font-semibold text-slate-700">Checkout Time</span>
            <input
              id="custom-checkout-time"
              name="checkoutTimeLabel"
              type="text"
              value={checkoutTimeLabel}
              onChange={(e) => setCheckoutTimeLabel(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border border-slate-300 bg-white text-slate-900 focus:outline-none focus:border-indigo-500"
              placeholder="e.g. 12:30 AM"
            />
          </label>
        </div>

        {/* 2. Custom Cart Items & Fees */}
        <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-3 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="font-bold text-slate-800">
              Custom Cart Items (Subtotal ₹{itemSubtotal} + Fees ₹{feesAndSurgeInr} ={' '}
              <span className="text-indigo-700 font-mono">₹{computedTotal}</span>)
            </span>
            <label htmlFor="custom-fees-surge" className="flex items-center gap-1.5">
              <span className="text-slate-600">Fees/Surge (₹):</span>
              <input
                id="custom-fees-surge"
                name="feesAndSurgeInr"
                type="number"
                min={0}
                max={2000}
                value={feesAndSurgeInr}
                onChange={(e) => setFeesAndSurgeInr(Math.max(0, Number(e.target.value) || 0))}
                className="w-20 px-2 py-1 rounded-lg border border-slate-300 bg-white font-mono text-slate-900"
              />
            </label>
          </div>

          <div className="space-y-1.5">
            {items.map((item, idx) => {
              const badge = itemBadgeInfo(item.tag);
              return (
                <div
                  key={`${item.name}-${idx}`}
                  className="flex items-center justify-between gap-2 px-3 py-2 rounded-xl bg-white border border-slate-200"
                >
                  <div className="min-w-0">
                    <span className="font-semibold text-slate-800">
                      {item.name}
                      {item.quantity > 1 && (
                        <span className="ml-1 text-indigo-700 font-mono">×{item.quantity}</span>
                      )}
                    </span>{' '}
                    <span className={`text-[10px] px-1.5 py-0.5 rounded ml-1 ${badge.classes}`}>
                      {badge.label}
                    </span>
                  </div>
                  <div className="flex items-center gap-2 shrink-0">
                    <div className="inline-flex items-center rounded-lg border border-slate-200 bg-slate-50">
                      <button
                        type="button"
                        disabled={item.quantity <= 1}
                        onClick={() => handleAdjustItemQuantity(idx, -1)}
                        aria-label={`Decrease quantity of ${item.name}`}
                        className="p-1 text-slate-600 hover:text-indigo-700 disabled:opacity-30 cursor-pointer"
                      >
                        <Minus className="w-3 h-3" />
                      </button>
                      <span className="px-1.5 font-mono text-[11px] font-bold text-slate-800">
                        {item.quantity}
                      </span>
                      <button
                        type="button"
                        onClick={() => handleAdjustItemQuantity(idx, 1)}
                        aria-label={`Increase quantity of ${item.name}`}
                        className="p-1 text-slate-600 hover:text-indigo-700 cursor-pointer"
                      >
                        <Plus className="w-3 h-3" />
                      </button>
                    </div>
                    <span className="font-mono font-bold text-slate-900">₹{item.priceInr}</span>
                    <button
                      type="button"
                      disabled={items.length <= 1}
                      onClick={() => handleRemoveItem(idx)}
                      aria-label={`Remove ${item.name}`}
                      className="p-1 rounded-md text-slate-400 hover:text-rose-600 disabled:opacity-30 cursor-pointer"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>

          {/* Add New Item Row */}
          <div className="flex flex-wrap items-center gap-2 pt-1">
            <input
              id="custom-new-item-name"
              name="newItemName"
              type="text"
              value={newItemName}
              onChange={(e) => setNewItemName(e.target.value)}
              placeholder="Add item (e.g. Choco Lava Cake or Roti Sabzi)"
              className="flex-1 min-w-[160px] px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-slate-900"
            />
            <input
              id="custom-new-item-price"
              name="newItemPrice"
              type="number"
              min={10}
              value={newItemPrice}
              onChange={(e) => setNewItemPrice(e.target.value)}
              placeholder="₹ Price"
              className="w-20 px-2.5 py-1.5 rounded-lg border border-slate-300 bg-white font-mono text-slate-900"
            />
            <select
              id="custom-new-item-tag"
              name="newItemTag"
              aria-label="New Item Category"
              value={newItemTag}
              onChange={(e) =>
                setNewItemTag(
                  e.target.value as 'heavy-meal' | 'homestyle-meal' | 'indulgence-dessert'
                )
              }
              className="px-2.5 py-1.5 rounded-lg border border-slate-300 bg-white text-[11px] text-slate-800 focus:outline-none focus:border-indigo-500"
            >
              <option value="heavy-meal">Regular Meal (heavy-meal)</option>
              <option value="homestyle-meal">Healthy / Homestyle (homestyle-meal)</option>
              <option value="indulgence-dessert">Impulse / Junk Add-on (indulgence-dessert)</option>
            </select>
            <button
              type="button"
              onClick={handleAddItem}
              disabled={!newItemName.trim()}
              className="px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-900 text-white font-semibold flex items-center gap-1 disabled:opacity-40 cursor-pointer"
            >
              <Plus className="w-3.5 h-3.5" />
              Add
            </button>
          </div>
        </div>

        {/* 3. Fitbit Biometric Sliders */}
        <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-3 text-xs">
          <div className="font-bold text-slate-800 flex items-center gap-1.5">
            <Activity className="w-4 h-4 text-teal-600" />
            Fitbit Wearable Biometrics
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
            <label htmlFor="custom-sleep-slider" className="space-y-1 block">
              <div className="flex justify-between">
                <span className="text-slate-600">Sleep Last Night</span>
                <span className="font-mono font-bold text-slate-900">
                  {sleepHours.toFixed(1)} hrs
                </span>
              </div>
              <input
                id="custom-sleep-slider"
                name="sleepHours"
                type="range"
                min={3}
                max={9}
                step={0.1}
                value={sleepHours}
                onChange={(e) => setSleepHours(Number(e.target.value))}
                className="w-full accent-indigo-600 cursor-pointer"
              />
            </label>

            <label htmlFor="custom-stress-slider" className="space-y-1 block">
              <div className="flex justify-between">
                <span className="text-slate-600">HRV Stress Score</span>
                <span className="font-mono font-bold text-slate-900">{hrvStressScore} / 100</span>
              </div>
              <input
                id="custom-stress-slider"
                name="hrvStressScore"
                type="range"
                min={15}
                max={98}
                step={1}
                value={hrvStressScore}
                onChange={(e) => setHrvStressScore(Number(e.target.value))}
                className="w-full accent-indigo-600 cursor-pointer"
              />
            </label>

            <label htmlFor="custom-steps-slider" className="space-y-1 block">
              <div className="flex justify-between">
                <span className="text-slate-600">Steps Today</span>
                <span className="font-mono font-bold text-slate-900">
                  {stepsToday.toLocaleString()}
                </span>
              </div>
              <input
                id="custom-steps-slider"
                name="stepsToday"
                type="range"
                min={300}
                max={12000}
                step={100}
                value={stepsToday}
                onChange={(e) => setStepsToday(Number(e.target.value))}
                className="w-full accent-indigo-600 cursor-pointer"
              />
            </label>
          </div>
        </div>

        {/* 4. Cross-App 48h Receipt Memory Controls */}
        <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-2.5 text-xs">
          <div className="font-bold text-slate-800 flex items-center gap-1.5">
            <Receipt className="w-4 h-4 text-indigo-600" />
            48-Hour Cross-App Receipt Memory (Layer 2 Perjury Input)
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
            <label
              htmlFor="custom-zepto-receipt"
              className="p-2.5 rounded-xl bg-white border border-slate-200 flex items-start gap-2 cursor-pointer"
            >
              <input
                id="custom-zepto-receipt"
                name="includeZeptoGroceries"
                type="checkbox"
                checked={includeZeptoGroceries}
                onChange={(e) => setIncludeZeptoGroceries(e.target.checked)}
                className="mt-0.5 accent-indigo-600"
              />
              <div>
                <div className="font-semibold text-slate-800">
                  48h {effectiveZeptoReceipt.sourceApp} Grocery Delivery
                </div>
                <div className="text-[11px] text-slate-500">
                  {effectiveZeptoReceipt.items.join(', ')} ({effectiveZeptoReceipt.timeAgoLabel}) —
                  catches &ldquo;empty fridge&rdquo; lies
                </div>
              </div>
            </label>

            <label
              htmlFor="custom-meal-receipt"
              className="p-2.5 rounded-xl bg-white border border-slate-200 flex items-start gap-2 cursor-pointer"
            >
              <input
                id="custom-meal-receipt"
                name="includeEarlierMeal"
                type="checkbox"
                checked={includeEarlierMeal}
                onChange={(e) => setIncludeEarlierMeal(e.target.checked)}
                className="mt-0.5 accent-indigo-600"
              />
              <div>
                <div className="font-semibold text-slate-800">
                  Earlier {effectiveMealReceipt.sourceApp} Meal Today
                </div>
                <div className="text-[11px] text-slate-500">
                  {effectiveMealReceipt.items.join(', ')} ({effectiveMealReceipt.timeAgoLabel}) —
                  catches &ldquo;haven&apos;t eaten all day&rdquo;
                </div>
              </div>
            </label>
          </div>
        </div>

        {/* Submit / Apply Custom Data CTA */}
        <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
          <div className="text-xs text-slate-500">
            {computedTotal <= 240 && !includeZeptoGroceries && !includeEarlierMeal ? (
              <span className="text-emerald-700 font-semibold flex items-center gap-1">
                <CheckCircle2 className="w-3.5 h-3.5" />
                Clean ≤₹240 meal + 0 receipts → Expect &lt;30% Low Craving instant pay button!
              </span>
            ) : (
              <span>Click Apply to test this custom setup inside Tab 1&apos;s Virtual Phone.</span>
            )}
          </div>

          <button
            type="button"
            onClick={handleApplyCustom}
            className="px-5 py-3 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white font-bold text-sm flex items-center gap-2 shadow-sm transition cursor-pointer"
          >
            <span>Apply Custom Data &amp; Open Simulation</span>
            <ArrowRight className="w-4 h-4" />
          </button>
        </div>
      </section>
    </div>
  );
}
