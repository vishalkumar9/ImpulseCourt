import type { ReactNode } from 'react';
import { Activity, Signal, Wifi } from 'lucide-react';
import type { FitbitSnapshot, PhoneTab } from '../../types';

interface PhoneFrameProps {
  clockLabel: string;
  fitbit: FitbitSnapshot;
  activeTab: PhoneTab;
  onSelectTab: (tab: PhoneTab) => void;
  overlay?: ReactNode;
  children: ReactNode;
}

const TAB_CONFIG: Array<{
  id: PhoneTab;
  label: string;
  activeClasses: string;
}> = [
  {
    id: 'Swiggy',
    label: 'Swiggy',
    activeClasses: 'border-orange-400 bg-orange-50 text-orange-700',
  },
  {
    id: 'Zomato',
    label: 'Zomato',
    activeClasses: 'border-rose-400 bg-rose-50 text-rose-700',
  },
  {
    id: 'Zepto',
    label: 'Zepto',
    activeClasses: 'border-violet-400 bg-violet-50 text-violet-700',
  },
  {
    id: 'Fitbit',
    label: 'Fitbit',
    activeClasses: 'border-teal-400 bg-teal-50 text-teal-700',
  },
];

export function PhoneFrame({
  clockLabel,
  fitbit,
  activeTab,
  onSelectTab,
  overlay,
  children,
}: PhoneFrameProps) {
  const highRiskBiometrics = fitbit.hrvStressScore >= 70 || fitbit.sleepHours < 5.5;

  return (
    <div className="w-full max-w-[396px] rounded-[2.4rem] border-[5px] border-slate-300 bg-white shadow-[0_24px_60px_-18px_rgba(15,23,42,0.16)] overflow-hidden relative ring-1 ring-slate-200">
      {/* Top Speaker Notch & Status Shade */}
      <div className="px-5 pt-3 pb-2.5 bg-slate-50 border-b border-slate-200 space-y-2">
        <div className="flex items-center justify-between text-[11px] font-mono text-slate-600">
          <span className="font-bold tracking-tight text-slate-800">{clockLabel}</span>
          <div className="w-20 h-2 rounded-full bg-slate-200 border border-slate-300/80" />
          <div className="flex items-center gap-1.5 text-slate-500">
            <Signal className="w-3 h-3" />
            <Wifi className="w-3 h-3" />
            <span>78%</span>
          </div>
        </div>

        {/* Live Fitbit Wearable Pill Inside Phone Status Shade */}
        <button
          type="button"
          onClick={() => onSelectTab('Fitbit')}
          className="w-full rounded-xl px-2.5 py-1.5 bg-white border border-slate-200 hover:border-teal-400 transition flex items-center justify-between text-[11px] group shadow-2xs cursor-pointer"
        >
          <span className="flex items-center gap-1.5 font-bold text-slate-800">
            <span
              className={`w-2 h-2 rounded-full ${
                highRiskBiometrics ? 'bg-rose-500' : 'bg-emerald-500'
              }`}
            />
            <Activity className="w-3 h-3 text-teal-600" />
            <span>Fitbit Live</span>
          </span>
          <span className="font-mono text-slate-500 group-hover:text-slate-800 transition">
            Sleep {fitbit.sleepHours.toFixed(1)}h • Stress {fitbit.hrvStressScore} •{' '}
            {fitbit.stepsToday.toLocaleString()} stp
          </span>
        </button>
      </div>

      {/* 4-App Switcher Inside Virtual Smartphone */}
      <div className="grid grid-cols-4 gap-1.5 p-2 bg-white border-b border-slate-200 text-xs">
        {TAB_CONFIG.map((tab) => {
          const isActive = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              onClick={() => onSelectTab(tab.id)}
              className={`py-1.5 px-2 rounded-lg border transition cursor-pointer ${
                isActive
                  ? `${tab.activeClasses} font-bold shadow-2xs`
                  : 'border-transparent text-slate-500 hover:text-slate-800 hover:bg-slate-50 font-medium'
              }`}
            >
              {tab.label}
            </button>
          );
        })}
      </div>

      {/* Virtual Phone Screen Viewport */}
      <div className="relative h-[600px] flex flex-col bg-slate-50/70 overflow-hidden">
        <div className="flex-1 overflow-y-auto phone-scroll flex flex-col">{children}</div>

        {/* Slide-Up ImpulseCourt Courtroom Overlay */}
        {overlay}
      </div>

      {/* Bottom Gesture Home Bar */}
      <div className="py-2 bg-white border-t border-slate-200 flex justify-center">
        <div className="w-28 h-1 rounded-full bg-slate-300" />
      </div>
    </div>
  );
}
