import { useState } from 'react';
import {
  Activity,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  Footprints,
  Gavel,
  Mic,
  Play,
  Receipt,
  Scissors,
  ShieldCheck,
  Sliders,
  Sparkles,
  Ticket,
  Volume2,
} from 'lucide-react';

interface IntroScreenProps {
  sarvamMode: string;
  onStartSimulation: () => void;
  onOpenScenarioBuilder: () => void;
}

interface IntroSlide {
  stepBadge: string;
  title: string;
  subtitle: string;
  highlights: string[];
}

const SLIDES: IntroSlide[] = [
  {
    stepBadge: 'Step 1 of 3 • Checkout Firewall',
    title: 'Intercepts Late-Night Cravings Before You Tap Pay',
    subtitle:
      'Swiggy, Zomato & Zepto checkouts are paired with live Fitbit Sleep, HRV Stress & 48-hour Cross-App meal history.',
    highlights: [
      'Detects hidden delivery/surge fees ("Laziness Tax") & free-delivery junk padding',
      'Reads Fitbit sleep deprivation (<5.5h) & cortisol stress spikes in real time',
      'Remembers what you ordered on Zepto or Zomato earlier—even across different apps',
    ],
  },
  {
    stepBadge: 'Step 2 of 3 • 100-Second Voice Trial',
    title: 'Argue Your Case Out Loud in Hinglish with Sarvam AI',
    subtitle:
      'Sarvam Prism scores emotional craving in milliseconds while an expressive AI Prosecutor challenges you in 100 seconds.',
    highlights: [
      'Sarvam Prism Craving Meter: <30% Low Craving unlocks instant payment right away',
      'Saaras v4 transcribes voice excuses across 12 Indian languages (Hinglish, Gujarati, Tamil, Kannada, Telugu, Bengali, Punjabi & more)',
      'Sarvam 105B + Bulbul v4 Flash responds as 6 AI Personas: CA Didi, Strict Dadaji, Indian Mom, Gym Coach, Sarcastic Bestie & Walk-Out Coach',
    ],
  },
  {
    stepBadge: 'Step 3 of 3 • 4-Layer Fact-Check & Fair Verdicts',
    title: 'Catches "Empty Fridge" Perjury—Rewards Real Discipline',
    subtitle:
      'Words alone cannot fool the court. Every claim is verified against 4 hard Java rules persisted in H2 DB.',
    highlights: [
      'Catches Perjury when cart desserts or recent Zepto groceries contradict your excuse',
      'Offers smart exits: Plea Deal Junk Trim, Fitbit Daily Step Goal Reset, or ≤₹240 Clean Meal Unlock',
      'Includes 1/Week Golden Cheat & Party Pass + Sarvam Vision OCR & Mayura v1 Localization',
    ],
  },
];

export function IntroScreen({
  sarvamMode,
  onStartSimulation,
  onOpenScenarioBuilder,
}: IntroScreenProps) {
  const [slideIdx, setSlideIdx] = useState(0);

  const slide = SLIDES[slideIdx];
  const isFirst = slideIdx === 0;
  const isLast = slideIdx === SLIDES.length - 1;

  const goPrev = () => setSlideIdx((i) => (i > 0 ? i - 1 : SLIDES.length - 1));
  const goNext = () => setSlideIdx((i) => (i < SLIDES.length - 1 ? i + 1 : 0));

  return (
    <div className="min-h-screen bg-gradient-to-b from-slate-50 via-white to-indigo-50/40 text-slate-900 flex flex-col justify-between px-4 py-6 sm:px-8 sm:py-8">
      {/* Top Minimal Brand Strip */}
      <div className="max-w-6xl w-full mx-auto flex items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-xl bg-indigo-600 text-white flex items-center justify-center font-extrabold text-sm shadow-sm">
            IC
          </div>
          <div>
            <div className="flex items-center gap-2">
              <span className="font-extrabold text-base sm:text-lg tracking-tight text-slate-900">
                ImpulseCourt
              </span>
              <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-indigo-50 border border-indigo-200 text-indigo-700 font-semibold">
                Java 21 + 6 Sarvam APIs • {sarvamMode}
              </span>
            </div>
            <p className="text-xs text-slate-500 hidden sm:block">
              100-Second Voice AI Checkout Courtroom
            </p>
          </div>
        </div>

        <button
          type="button"
          onClick={onStartSimulation}
          className="text-xs font-semibold text-slate-600 hover:text-indigo-600 px-3 py-1.5 rounded-xl border border-slate-200 bg-white hover:border-indigo-200 transition cursor-pointer"
        >
          Skip Intro →
        </button>
      </div>

      {/* Center Split Animated Demo Showcase with Left & Right Arrow Controls */}
      <div className="max-w-6xl w-full mx-auto my-8">
        <div className="relative bg-white border border-slate-200/90 rounded-3xl shadow-[0_20px_50px_-20px_rgba(15,23,42,0.08)] p-6 sm:p-10">
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 lg:gap-10 items-center">
            {/* LEFT PANEL: Animated Story & Controls */}
            <div key={`left-${slideIdx}`} className="lg:col-span-6 space-y-5 animate-intro-left">
              <span className="inline-flex items-center gap-1.5 text-xs font-bold px-3 py-1 rounded-full bg-indigo-50 text-indigo-700 border border-indigo-200/80">
                <Sparkles className="w-3.5 h-3.5" />
                {slide.stepBadge}
              </span>

              <h1 className="text-2xl sm:text-3xl font-extrabold tracking-tight text-slate-900 leading-tight">
                {slide.title}
              </h1>

              <p className="text-sm sm:text-base text-slate-600 leading-relaxed">
                {slide.subtitle}
              </p>

              <ul className="space-y-2.5 pt-1">
                {slide.highlights.map((point) => (
                  <li key={point} className="flex items-start gap-2.5 text-xs sm:text-sm text-slate-700">
                    <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0 mt-0.5" />
                    <span>{point}</span>
                  </li>
                ))}
              </ul>

              {/* Primary CTAs */}
              <div className="pt-3 flex flex-wrap items-center gap-3">
                <button
                  type="button"
                  onClick={onStartSimulation}
                  className="px-5 py-3 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white font-bold text-sm flex items-center gap-2 shadow-md shadow-indigo-200 transition cursor-pointer"
                >
                  <Play className="w-4 h-4 fill-current" />
                  Open Live Simulation
                </button>
                <button
                  type="button"
                  onClick={onOpenScenarioBuilder}
                  className="px-4 py-3 rounded-xl bg-slate-100 hover:bg-slate-200/80 text-slate-800 font-semibold text-sm flex items-center gap-2 border border-slate-200 transition cursor-pointer"
                >
                  <Sliders className="w-4 h-4 text-indigo-600" />
                  Set Your Own Test Data
                </button>
              </div>
            </div>

            {/* RIGHT PANEL: Animated Visual Demo Card */}
            <div key={`right-${slideIdx}`} className="lg:col-span-6 animate-intro-right">
              <div className="rounded-2xl bg-slate-50 border border-slate-200 p-5 sm:p-6 space-y-4">
                {slideIdx === 0 && (
                  <div className="space-y-3.5 animate-float-gentle">
                    <div className="flex items-center justify-between bg-white p-3.5 rounded-2xl border border-slate-200 shadow-xs">
                      <div>
                        <span className="text-[10px] font-extrabold px-2 py-0.5 rounded bg-orange-500 text-white uppercase">
                          SWIGGY • 12:42 AM
                        </span>
                        <div className="font-bold text-sm text-slate-900 mt-1">
                          Midnight Biryani + Choco Lava Cake
                        </div>
                        <div className="text-xs text-slate-500">Includes ₹61 late-night surge &amp; fees</div>
                      </div>
                      <span className="font-mono font-extrabold text-base text-slate-900">₹615</span>
                    </div>

                    <div className="grid grid-cols-2 gap-3">
                      <div className="bg-white p-3.5 rounded-2xl border border-rose-200 space-y-1">
                        <div className="flex items-center gap-1.5 text-xs font-bold text-rose-600">
                          <Activity className="w-3.5 h-3.5" />
                          Fitbit Biometrics
                        </div>
                        <div className="font-mono text-sm font-bold text-slate-900">
                          4.9h Sleep • 88 Stress
                        </div>
                        <div className="text-[11px] text-slate-500">Severe sleep debt &amp; cortisol spike</div>
                      </div>

                      <div className="bg-white p-3.5 rounded-2xl border border-indigo-200 space-y-1">
                        <div className="flex items-center gap-1.5 text-xs font-bold text-indigo-600">
                          <Receipt className="w-3.5 h-3.5" />
                          Cross-App Memory
                        </div>
                        <div className="font-mono text-sm font-bold text-slate-900">
                          2 Recent Receipts
                        </div>
                        <div className="text-[11px] text-slate-500">Zepto groceries + Zomato meal</div>
                      </div>
                    </div>

                    <div className="bg-indigo-600 text-white p-3 rounded-xl flex items-center justify-between text-xs font-semibold">
                      <span>Tap &ldquo;Proceed to Pay&rdquo; → Courtroom Intercepts</span>
                      <span className="font-mono bg-white/20 px-2 py-0.5 rounded">100s Window</span>
                    </div>
                  </div>
                )}

                {slideIdx === 1 && (
                  <div className="space-y-3.5 animate-float-gentle">
                    {/* Consistent 93% High-Risk Biryani Craving Meter Preview */}
                    <div className="bg-white p-3.5 rounded-2xl border border-rose-200 space-y-2.5 shadow-xs">
                      <div className="flex items-center justify-between text-xs">
                        <span className="font-bold text-slate-700 flex items-center gap-1.5">
                          <Gavel className="w-3.5 h-3.5 text-indigo-600" />
                          Sarvam Prism Craving Meter
                        </span>
                        <span className="font-mono font-bold text-rose-600">
                          93% HIGH RISK
                        </span>
                      </div>
                      <div className="w-full h-2.5 rounded-full bg-slate-100 overflow-hidden">
                        <div className="h-full bg-rose-500 rounded-full" style={{ width: '93%' }} />
                      </div>
                      <div className="flex items-center justify-between pt-1">
                        <span className="text-[11px] text-slate-500">
                          Checkout paused on ₹615 Biryani + Choco Lava — defend to unlock!
                        </span>
                        <span className="text-[11px] font-bold px-2.5 py-1 rounded-lg bg-rose-600 text-white shrink-0">
                          Trial Active
                        </span>
                      </div>
                    </div>

                    <div className="bg-indigo-50/70 p-3.5 rounded-2xl border border-indigo-200 space-y-2">
                      <div className="flex items-center justify-between text-xs">
                        <span className="font-bold text-indigo-700 flex items-center gap-1.5">
                          <Volume2 className="w-3.5 h-3.5" />
                          Forensic CA Didi • Bulbul v4 Flash
                        </span>
                        <div className="flex items-center gap-0.5 h-3.5">
                          <span className="w-1 h-3 bg-indigo-500 rounded wave-bar" />
                          <span
                            className="w-1 h-3.5 bg-indigo-500 rounded wave-bar"
                            style={{ animationDelay: '0.15s' }}
                          />
                          <span
                            className="w-1 h-2.5 bg-indigo-500 rounded wave-bar"
                            style={{ animationDelay: '0.3s' }}
                          />
                        </div>
                      </div>
                      <p className="text-xs text-slate-700 font-medium leading-relaxed">
                        &ldquo;Raat ke 12:42 pe ₹615 ki Biryani + Choco Lava? 18 ghante pehle Zepto se paneer aur eggs aaye hain—100 seconds mein sach batao!&rdquo;
                      </p>
                    </div>

                    <div className="bg-white p-3 rounded-xl border border-slate-200 flex items-center justify-between text-xs">
                      <span className="flex items-center gap-2 font-semibold text-slate-700">
                        <Mic className="w-4 h-4 text-indigo-600" />
                        Saaras v4 Hinglish Voice / Text Defense
                      </span>
                      <span className="font-mono text-[11px] text-slate-500">hi-IN • codemix</span>
                    </div>
                  </div>
                )}

                {slideIdx === 2 && (
                  <div className="space-y-3 animate-float-gentle">
                    <div className="grid grid-cols-2 gap-2.5 text-xs">
                      <div className="bg-white p-3 rounded-2xl border border-rose-200 space-y-1">
                        <div className="font-bold text-rose-600 flex items-center gap-1.5">
                          <Gavel className="w-3.5 h-3.5" />
                          45m Craving Lock
                        </div>
                        <p className="text-[11px] text-slate-600">
                          Catches &ldquo;empty fridge&rdquo; perjury &amp; banks ₹615 into your Saved Jar.
                        </p>
                      </div>

                      <div className="bg-white p-3 rounded-2xl border border-amber-200 space-y-1">
                        <div className="font-bold text-amber-700 flex items-center gap-1.5">
                          <Scissors className="w-3.5 h-3.5" />
                          Plea Deal Trim
                        </div>
                        <p className="text-[11px] text-slate-600">
                          Strips ₹370 junk padding &amp; unlocks ₹120 essentials right away.
                        </p>
                      </div>

                      <div className="bg-white p-3 rounded-2xl border border-sky-200 space-y-1">
                        <div className="font-bold text-sky-700 flex items-center gap-1.5">
                          <Footprints className="w-3.5 h-3.5" />
                          Fitbit Daily Step Goal Reset
                        </div>
                        <p className="text-[11px] text-slate-600">
                          Interactive step slider drops HRV stress &amp; unlocks payment below 30%.
                        </p>
                      </div>

                      <div className="bg-white p-3 rounded-2xl border border-emerald-200 space-y-1">
                        <div className="font-bold text-emerald-700 flex items-center gap-1.5">
                          <Ticket className="w-3.5 h-3.5" />
                          1/Week Cheat Pass
                        </div>
                        <p className="text-[11px] text-slate-600">
                          Guilt-free party unlock (1/1 → 0/1 persisted in H2 until Monday).
                        </p>
                      </div>
                    </div>

                    <div className="bg-emerald-50 border border-emerald-200 p-3 rounded-xl flex items-center justify-between text-xs text-emerald-800 font-semibold">
                      <span className="flex items-center gap-1.5">
                        <ShieldCheck className="w-4 h-4 text-emerald-600" />
                        2 Clean Workspace Tabs: Simulation Timeline + Custom Data Sandbox
                      </span>
                    </div>
                  </div>
                )}
              </div>
            </div>
          </div>

          {/* Bottom Arrow Demo Navigation Bar (Left & Right Arrows + Slide Dots) */}
          <div className="mt-8 pt-5 border-t border-slate-100 flex items-center justify-between gap-4">
            <button
              type="button"
              onClick={goPrev}
              aria-label="Previous demo slide"
              className="px-3.5 py-2 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 hover:border-indigo-300 text-slate-700 font-semibold text-xs flex items-center gap-1.5 shadow-2xs transition cursor-pointer"
            >
              <ArrowLeft className="w-4 h-4" />
              <span>{isFirst ? 'Last Slide' : 'Previous'}</span>
            </button>

            <div className="flex items-center gap-2">
              {SLIDES.map((s, idx) => (
                <button
                  key={s.stepBadge}
                  type="button"
                  onClick={() => setSlideIdx(idx)}
                  aria-label={`Go to slide ${idx + 1}`}
                  className={`h-2.5 rounded-full transition-all cursor-pointer ${
                    idx === slideIdx
                      ? 'w-8 bg-indigo-600'
                      : 'w-2.5 bg-slate-200 hover:bg-slate-300'
                  }`}
                />
              ))}
            </div>

            <button
              type="button"
              onClick={isLast ? onStartSimulation : goNext}
              aria-label="Next demo slide"
              className={`px-3.5 py-2 rounded-xl font-semibold text-xs flex items-center gap-1.5 transition cursor-pointer ${
                isLast
                  ? 'bg-emerald-600 hover:bg-emerald-700 text-white shadow-sm'
                  : 'border border-slate-200 bg-white hover:bg-slate-50 hover:border-indigo-300 text-slate-700 shadow-2xs'
              }`}
            >
              <span>{isLast ? 'Start Simulation' : 'Next Demo'}</span>
              <ArrowRight className="w-4 h-4" />
            </button>
          </div>
        </div>
      </div>

      {/* Footer Note */}
      <div className="max-w-6xl w-full mx-auto text-center text-xs text-slate-400">
        Use the Left / Right arrow buttons to preview the demo flow, or jump directly into the Live Simulator.
      </div>
    </div>
  );
}
