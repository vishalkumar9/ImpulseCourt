import {
  Activity,
  ArrowLeft,
  CheckCircle2,
  Footprints,
  Gavel,
  HeartPulse,
  Moon,
  Receipt,
} from 'lucide-react';
import type { ScenarioPreset } from '../../types';

interface FitbitMiniAppProps {
  preset: ScenarioPreset;
  hasActiveTrial?: boolean;
  onReturnToTrial?: () => void;
  onBackToCart: () => void;
}

export function FitbitMiniApp({
  preset,
  hasActiveTrial,
  onReturnToTrial,
  onBackToCart,
}: FitbitMiniAppProps) {
  const { fitbit, crossAppEvidence } = preset;
  const lowSleep = fitbit.sleepHours < 6;
  const highStress = fitbit.hrvStressScore >= 70;
  const lowSteps = fitbit.stepsToday < 4500;

  return (
    <div className="p-3.5 space-y-3 flex-1 flex flex-col justify-between">
      <div className="space-y-3">
        {/* Fitbit Biometric Context Card */}
        <div className="p-3.5 rounded-2xl bg-white border border-teal-200 shadow-2xs space-y-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <div className="w-7 h-7 rounded-lg bg-teal-50 border border-teal-200 flex items-center justify-center">
                <Activity className="w-4 h-4 text-teal-600" />
              </div>
              <div>
                <h3 className="font-bold text-sm text-slate-900">Fitbit Biometric Context</h3>
                <p className="text-[10px] text-slate-500">Live signals fed to Sarvam Prism &amp; 105B</p>
              </div>
            </div>
            <span className="text-[10px] px-2 py-0.5 rounded-full bg-teal-50 text-teal-700 border border-teal-200 font-mono font-semibold">
              Synced Live
            </span>
          </div>

          <div className="grid grid-cols-3 gap-2 text-center">
            <div className="p-2.5 rounded-xl bg-slate-50 border border-slate-200 space-y-1">
              <Moon className="w-3.5 h-3.5 mx-auto text-indigo-600" />
              <div className="text-[10px] text-slate-500">Sleep</div>
              <div className="font-bold font-mono text-sm text-slate-900">
                {fitbit.sleepHours.toFixed(1)}h
              </div>
              <div
                className={`text-[10px] font-semibold ${
                  lowSleep ? 'text-rose-600' : 'text-emerald-600'
                }`}
              >
                {lowSleep ? 'High Ghrelin' : 'Recovered'}
              </div>
            </div>

            <div className="p-2.5 rounded-xl bg-slate-50 border border-slate-200 space-y-1">
              <Activity className="w-3.5 h-3.5 mx-auto text-amber-600" />
              <div className="text-[10px] text-slate-500">HRV Stress</div>
              <div className="font-bold font-mono text-sm text-slate-900">
                {fitbit.hrvStressScore}/100
              </div>
              <div
                className={`text-[10px] font-semibold ${
                  highStress ? 'text-rose-600' : 'text-emerald-600'
                }`}
              >
                {highStress ? 'Cortisol Spike' : 'Calm'}
              </div>
            </div>

            <div className="p-2.5 rounded-xl bg-slate-50 border border-slate-200 space-y-1">
              <Footprints className="w-3.5 h-3.5 mx-auto text-teal-600" />
              <div className="text-[10px] text-slate-500">Steps</div>
              <div className="font-bold font-mono text-sm text-slate-900">
                {fitbit.stepsToday.toLocaleString()}
              </div>
              <div
                className={`text-[10px] font-semibold ${
                  lowSteps ? 'text-amber-600' : 'text-emerald-600'
                }`}
              >
                {lowSteps ? 'Sedentary' : 'Active'}
              </div>
            </div>
          </div>

          <div className="p-2.5 rounded-xl bg-slate-50 border border-slate-200 flex items-center justify-between gap-2 text-[11px]">
            <span className="flex items-center gap-1.5 text-slate-700">
              <HeartPulse className="w-3.5 h-3.5 text-rose-500 shrink-0" />
              Resting HR: <strong className="font-mono">{fitbit.restingHeartRateBpm} bpm</strong>
            </span>
            <span className="text-[10px] text-slate-500 truncate">{fitbit.burnoutBanner}</span>
          </div>
        </div>

        {/* Cross-App Meal & 48h Grocery Memory Timeline */}
        <div className="p-3.5 rounded-2xl bg-white border border-slate-200 shadow-2xs space-y-2.5">
          <div className="flex items-center justify-between">
            <h3 className="font-bold text-sm text-slate-900 flex items-center gap-1.5">
              <Receipt className="w-4 h-4 text-indigo-600" />
              Cross-App Meal &amp; Grocery Memory
            </h3>
            <span className="text-[10px] font-mono text-slate-500">48h Window</span>
          </div>
          <p className="text-[11px] text-slate-500 leading-snug">
            Layer 2 Perjury Engine checks recent Zomato, Swiggy &amp; Zepto receipts together:
          </p>

          {crossAppEvidence.length === 0 ? (
            <div className="p-3 rounded-xl bg-emerald-50 border border-emerald-200 flex items-start gap-2 text-xs text-emerald-800">
              <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0 mt-0.5" />
              <div>
                <div className="font-bold">Clean Slate (0 Orders &amp; 0 Groceries)</div>
                <p className="text-[11px] text-emerald-700 mt-0.5">
                  No same-day meals and no Zepto deliveries in 48 hours. Genuine hunger claims
                  ≤₹240 pass cleanly!
                </p>
              </div>
            </div>
          ) : (
            <div className="space-y-2">
              {crossAppEvidence.map((ev, idx) => (
                <div
                  key={`${ev.sourceApp}-${idx}`}
                  className="p-2.5 rounded-xl bg-slate-50 border border-slate-200 space-y-1"
                >
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-bold text-slate-800">
                      {ev.sourceApp}{' '}
                      <span className="text-[11px] font-normal text-slate-500">
                        • {ev.timeAgoLabel}
                      </span>
                    </span>
                    <span className="font-mono font-bold text-slate-800">₹{ev.amountInr}</span>
                  </div>
                  <div className="text-[11px] text-slate-600">{ev.summary}</div>
                  <div className="flex flex-wrap gap-1 pt-0.5">
                    {ev.items.map((item) => (
                      <span
                        key={item}
                        className="text-[10px] px-1.5 py-0.5 rounded bg-white text-slate-700 border border-slate-200"
                      >
                        {item}
                      </span>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>

      <div className="space-y-2">
        {hasActiveTrial && onReturnToTrial && (
          <button
            type="button"
            onClick={onReturnToTrial}
            className="w-full py-2.5 px-3 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white font-bold text-xs flex items-center justify-center gap-1.5 shadow-sm transition cursor-pointer"
          >
            <Gavel className="w-3.5 h-3.5" />
            Return to Active Courtroom Trial
          </button>
        )}

        <button
          type="button"
          onClick={onBackToCart}
          className="w-full py-2.5 px-3 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 text-slate-700 font-semibold text-xs flex items-center justify-center gap-1.5 shadow-2xs transition cursor-pointer"
        >
          <ArrowLeft className="w-3.5 h-3.5" />
          Back to Active {preset.appName} Cart
        </button>
      </div>
    </div>
  );
}
