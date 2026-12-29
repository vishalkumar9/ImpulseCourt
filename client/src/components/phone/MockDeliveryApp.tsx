import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  Loader2,
  RotateCcw,
  ShieldAlert,
  ShoppingBag,
  Sparkles,
} from 'lucide-react';
import type { CartItem, ScenarioPreset, TrimmedCartSummary } from '../../types';

interface MockDeliveryAppProps {
  preset: ScenarioPreset;
  trimmedCart: TrimmedCartSummary | null;
  checkoutUnlocked: boolean;
  unlockSecondsLeft: number | null;
  isUnlockExpired: boolean;
  paidOrderAmount: number | null;
  isIntercepting: boolean;
  onProceedToPay: () => void;
  onCompletePayment: (amountInr: number) => void;
  onResetOrder: () => void;
}

const INDULGENCE_TAGS = new Set([
  'indulgence-dessert',
  'mindless-snack',
  'sugar-spike',
  'midnight-caffeine',
  'comfort-carb',
  'padding',
  'impulse-addon',
]);

function isPaddingItem(item: CartItem): boolean {
  return INDULGENCE_TAGS.has(item.tag.toLowerCase());
}

function getBrandStyle(appName: string) {
  const normalized = appName.toLowerCase();
  if (normalized.includes('swiggy')) {
    return {
      badge: 'bg-[#FC8019] text-white',
      button: 'bg-[#FC8019] hover:bg-[#ea7310] text-white',
      accentBorder: 'border-orange-200',
      etaLabel: '34 mins • Delivery',
    };
  }
  if (normalized.includes('zepto')) {
    return {
      badge: 'bg-[#7C3AED] text-white',
      button: 'bg-[#7C3AED] hover:bg-[#6d28d9] text-white',
      accentBorder: 'border-violet-200',
      etaLabel: '9 mins • Instant Delivery',
    };
  }
  return {
    badge: 'bg-[#E23744] text-white',
    button: 'bg-[#E23744] hover:bg-[#cc2d39] text-white',
    accentBorder: 'border-rose-200',
    etaLabel: '26 mins • Live Kitchen',
  };
}

export function MockDeliveryApp({
  preset,
  trimmedCart,
  checkoutUnlocked,
  unlockSecondsLeft,
  isUnlockExpired,
  paidOrderAmount,
  isIntercepting,
  onProceedToPay,
  onCompletePayment,
  onResetOrder,
}: MockDeliveryAppProps) {
  const brand = getBrandStyle(preset.appName);
  const feeRatio =
    preset.itemSubtotalInr > 0
      ? Math.round((preset.feesAndSurgeInr / preset.itemSubtotalInr) * 100)
      : 0;
  const hasPadding = preset.items.some(isPaddingItem);
  const keptByName = new Map<string, CartItem>();
  if (trimmedCart) {
    for (const k of trimmedCart.keptItems) {
      keptByName.set(k.name.trim().toLowerCase(), k);
    }
  }
  const keptSubtotal = trimmedCart
    ? trimmedCart.keptItems.reduce((sum, item) => sum + item.priceInr, 0)
    : preset.itemSubtotalInr;
  const totalSavedFromOriginal = trimmedCart
    ? Math.max(trimmedCart.savedInr, preset.totalInr - trimmedCart.trimmedTotalInr)
    : 0;
  const displayedTotal = trimmedCart ? trimmedCart.trimmedTotalInr : preset.totalInr;

  // Order Confirmed Screen (shown after clicking Proceed & Pay when <30% Craving or Unlocked)
  if (paidOrderAmount !== null) {
    return (
      <div className="p-5 flex-1 flex flex-col items-center justify-center text-center space-y-4 bg-white">
        <div className="w-16 h-16 rounded-full bg-emerald-100 border border-emerald-200 flex items-center justify-center text-emerald-600 shadow-xs">
          <CheckCircle2 className="w-9 h-9" />
        </div>
        <div className="space-y-1">
          <span className={`text-[10px] font-extrabold px-2.5 py-0.5 rounded-full uppercase ${brand.badge}`}>
            {preset.appName} Order Confirmed
          </span>
          <h2 className="text-lg font-extrabold text-slate-900 pt-1">
            Paid ₹{paidOrderAmount} via GPay UPI
          </h2>
          <p className="text-xs text-slate-500 max-w-[270px] mx-auto leading-relaxed">
            Cleared by ImpulseCourt ({preset.merchantName}). Estimated arrival:{' '}
            <strong className="text-slate-700">{brand.etaLabel.split('•')[0].trim()}</strong>.
          </p>
        </div>

        {trimmedCart && totalSavedFromOriginal > 0 && (
          <div className="px-3.5 py-2 rounded-xl bg-emerald-50 border border-emerald-200 text-xs text-emerald-800 font-semibold">
            Plea Deal saved you ₹{totalSavedFromOriginal} in impulse padding!
          </div>
        )}

        <button
          type="button"
          onClick={onResetOrder}
          className="mt-2 px-4 py-2.5 rounded-xl border border-slate-200 bg-slate-50 hover:bg-slate-100 text-slate-700 font-semibold text-xs flex items-center gap-1.5 transition cursor-pointer"
        >
          <RotateCcw className="w-3.5 h-3.5" />
          Back to Cart / Test Another Run
        </button>
      </div>
    );
  }

  return (
    <div className="p-3.5 space-y-3 flex-1 flex flex-col justify-between">
      <div className="space-y-2.5">
        {/* App & Merchant Card */}
        <div
          className={`p-3 rounded-2xl bg-white border ${brand.accentBorder} shadow-2xs flex items-start justify-between gap-2`}
        >
          <div className="min-w-0">
            <div className="flex items-center gap-1.5 flex-wrap">
              <span
                className={`text-[10px] font-extrabold px-2 py-0.5 rounded-md tracking-wider uppercase ${brand.badge}`}
              >
                {preset.appName}
              </span>
              <span className="text-[11px] text-slate-500 flex items-center gap-1">
                <Clock className="w-3 h-3" />
                {brand.etaLabel}
              </span>
            </div>
            <h2 className="font-bold text-sm text-slate-900 mt-1.5 truncate">
              {preset.merchantName}
            </h2>
            <p className="text-[11px] text-slate-500 mt-0.5 leading-snug">{preset.subtitle}</p>
          </div>
          <span
            className={`text-[11px] font-mono px-2 py-1 rounded-lg font-semibold shrink-0 border ${
              feeRatio >= 15
                ? 'bg-rose-50 text-rose-700 border-rose-200'
                : 'bg-emerald-50 text-emerald-700 border-emerald-200'
            }`}
          >
            {feeRatio}% Fees
          </span>
        </div>

        {/* Cart Line Items */}
        <div className="p-3 rounded-2xl bg-white border border-slate-200 shadow-2xs space-y-2">
          <div className="flex items-center justify-between text-[11px] font-semibold">
            <span className="text-slate-500 uppercase tracking-wider flex items-center gap-1.5">
              <ShoppingBag className="w-3.5 h-3.5 text-slate-400" />
              Cart Items (
              {trimmedCart
                ? `${trimmedCart.keptItems.length}/${preset.items.length}`
                : preset.items.length}
              )
            </span>
            {trimmedCart ? (
              <span className="text-emerald-700 flex items-center gap-1">
                <CheckCircle2 className="w-3.5 h-3.5" />
                Trimmed (-₹{totalSavedFromOriginal})
              </span>
            ) : hasPadding ? (
              <span className="text-amber-700 flex items-center gap-1">
                <AlertTriangle className="w-3.5 h-3.5" />
                Impulse Add-on
              </span>
            ) : (
              <span className="text-emerald-700 flex items-center gap-1">
                <Sparkles className="w-3.5 h-3.5" />
                Clean Cart
              </span>
            )}
          </div>

          <div className="space-y-1.5">
            {preset.items.map((item, idx) => {
              const padding = isPaddingItem(item);
              const keptMatch = trimmedCart
                ? keptByName.get(item.name.trim().toLowerCase())
                : item;
              const isRemoved = Boolean(trimmedCart && !keptMatch);
              const isReduced = Boolean(
                trimmedCart &&
                  keptMatch &&
                  (keptMatch.quantity < item.quantity || keptMatch.priceInr < item.priceInr)
              );
              const reducedAmount = isReduced && keptMatch ? item.priceInr - keptMatch.priceInr : 0;
              return (
                <div
                  key={`${item.name}-${idx}`}
                  className={`flex items-center justify-between p-2.5 rounded-xl border transition ${
                    isRemoved
                      ? 'bg-slate-50 border-slate-200 opacity-55'
                      : isReduced
                      ? 'bg-emerald-50/50 border-emerald-200'
                      : padding
                      ? 'bg-amber-50/60 border-amber-200'
                      : 'bg-slate-50/70 border-slate-200/80'
                  }`}
                >
                  <div className="min-w-0 pr-2">
                    <div
                      className={`text-xs font-semibold truncate ${
                        isRemoved ? 'line-through text-slate-400' : 'text-slate-800'
                      }`}
                    >
                      {item.name}
                      {isReduced && keptMatch ? (
                        <span className="ml-1 font-mono text-[11px]">
                          <span className="line-through text-slate-400">×{item.quantity}</span>{' '}
                          <span className="text-emerald-700 font-bold">×{keptMatch.quantity}</span>
                        </span>
                      ) : (
                        item.quantity > 1 &&
                        !item.name.toLowerCase().includes(`x${item.quantity}`) &&
                        !item.name.toLowerCase().includes(`×${item.quantity}`) &&
                        ` ×${item.quantity}`
                      )}
                    </div>
                    <div className="flex items-center gap-1.5 mt-0.5">
                      {isRemoved ? (
                        <span className="text-[10px] font-semibold text-emerald-700">
                          Removed by Plea Deal
                        </span>
                      ) : isReduced ? (
                        <span className="text-[10px] font-semibold text-emerald-700">
                          Reduced count (-₹{reducedAmount})
                        </span>
                      ) : padding ? (
                        <span className="text-[10px] font-medium text-amber-700">
                          Impulse / Padding ({item.tag})
                        </span>
                      ) : (
                        <span className="text-[10px] text-slate-500">Primary ({item.tag})</span>
                      )}
                    </div>
                  </div>
                  {isReduced && keptMatch ? (
                    <div className="font-mono text-xs font-bold shrink-0 text-right">
                      <span className="line-through text-slate-400 mr-1.5 font-normal">
                        ₹{item.priceInr}
                      </span>
                      <span className="text-emerald-700">₹{keptMatch.priceInr}</span>
                    </div>
                  ) : (
                    <span
                      className={`font-mono text-xs font-bold shrink-0 ${
                        isRemoved ? 'line-through text-slate-400' : 'text-slate-900'
                      }`}
                    >
                      ₹{keptMatch ? keptMatch.priceInr : item.priceInr}
                    </span>
                  )}
                </div>
              );
            })}
          </div>
        </div>

        {/* Bill Details */}
        <div className="p-3 rounded-2xl bg-white border border-slate-200 shadow-2xs space-y-1.5 text-xs">
          <div className="text-[11px] font-semibold text-slate-500 uppercase tracking-wider pb-1 border-b border-slate-100">
            Bill Summary
          </div>
          <div className="flex justify-between text-slate-600">
            <span>Item Subtotal</span>
            {trimmedCart && keptSubtotal < preset.itemSubtotalInr ? (
              <span className="font-mono">
                <span className="line-through text-slate-400 mr-1.5">
                  ₹{preset.itemSubtotalInr}
                </span>
                <strong className="text-slate-900">₹{keptSubtotal}</strong>
              </span>
            ) : (
              <span className="font-mono text-slate-800">₹{keptSubtotal}</span>
            )}
          </div>
          <div className="flex justify-between">
            <span className="text-slate-600">Delivery, Surge &amp; GST</span>
            <span className="font-mono text-rose-600 font-semibold">+₹{preset.feesAndSurgeInr}</span>
          </div>
          {trimmedCart && (
            <div className="flex justify-between text-emerald-700">
              <span>Plea Deal Trimmed</span>
              <span className="font-mono font-semibold">-₹{totalSavedFromOriginal}</span>
            </div>
          )}
          <div className="pt-1.5 border-t border-slate-100 flex justify-between items-baseline">
            <span className="font-bold text-sm text-slate-900">To Pay</span>
            <span className="font-mono font-extrabold text-base text-slate-900">
              ₹{displayedTotal}
            </span>
          </div>
        </div>

        {/* Cross-App Memory Preview Banner */}
        {preset.crossAppEvidence.length > 0 && (
          <div className="px-3 py-2 rounded-xl bg-indigo-50 border border-indigo-200/80 text-[11px] text-indigo-900 flex items-start gap-2">
            <ShieldAlert className="w-3.5 h-3.5 text-indigo-600 shrink-0 mt-0.5" />
            <span>
              <strong>Cross-App Memory:</strong> {preset.crossAppEvidence.length} recent{' '}
              {preset.crossAppEvidence.map((e) => e.sourceApp).join(' & ')} receipt(s) on file.
            </span>
          </div>
        )}
      </div>

      {/* Sticky Checkout Trigger */}
      <div className="pt-2.5 space-y-2">
        <div className="px-3 py-1.5 rounded-xl bg-white border border-slate-200 flex items-center justify-between text-[11px]">
          <span className="text-slate-500">
            Pay via <strong className="text-slate-800">GPay UPI ••4821</strong>
          </span>
          <span className="text-indigo-600 font-semibold">Guarded by ImpulseCourt</span>
        </div>

        {isUnlockExpired && (
          <div className="px-3 py-2 rounded-xl bg-amber-50 border border-amber-200 text-[11px] text-amber-900 font-semibold flex items-center gap-1.5">
            <Clock className="w-3.5 h-3.5 text-amber-600 shrink-0" />
            <span>90s unlock window expired — tap Proceed to Pay to re-verify.</span>
          </div>
        )}

        {checkoutUnlocked && !isUnlockExpired ? (
          <button
            type="button"
            onClick={() => onCompletePayment(displayedTotal)}
            className="w-full py-3 px-4 rounded-xl font-bold text-sm flex items-center justify-between shadow-md bg-emerald-600 hover:bg-emerald-700 text-white transition cursor-pointer"
          >
            <span className="flex items-center gap-2">
              <CheckCircle2 className="w-4 h-4" />
              Complete Payment • Pay ₹{displayedTotal}
            </span>
            <span className="text-[11px] font-mono px-2 py-0.5 rounded-md bg-white/20">
              {unlockSecondsLeft !== null ? `${unlockSecondsLeft}s left →` : 'Unlocked →'}
            </span>
          </button>
        ) : (
          <button
            type="button"
            disabled={isIntercepting}
            onClick={onProceedToPay}
            className={`w-full py-3 px-4 rounded-xl font-bold text-sm flex items-center justify-between shadow-md transition cursor-pointer disabled:opacity-60 ${brand.button}`}
          >
            <span className="flex items-center gap-2">
              {isIntercepting && <Loader2 className="w-4 h-4 animate-spin" />}
              Proceed to Pay ₹{displayedTotal}
            </span>
            <span className="text-[11px] font-mono px-2 py-0.5 rounded-md bg-black/15">
              {isIntercepting ? 'Checking...' : 'Tap → Trial'}
            </span>
          </button>
        )}
      </div>
    </div>
  );
}
