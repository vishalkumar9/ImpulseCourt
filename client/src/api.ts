import type {
  CompletePaymentResponse,
  CourtCaseRecord,
  DefendTextRequest,
  DefenseResponse,
  GuardrailSummary,
  HealthResponse,
  InterceptRequest,
  InterceptResponse,
  LocalizedVerdictResponse,
  PersonaId,
  ScenarioPreset,
  SupportedLanguage,
  VisionCartParseResponse,
  WalkOutResponse,
} from './types';

async function parseJsonOrThrow<T>(res: Response): Promise<T> {
  if (!res.ok) {
    let message = `Request failed (${res.status})`;
    try {
      const errBody = (await res.json()) as { message?: string };
      if (errBody?.message) {
        message = errBody.message;
      }
    } catch {
      // Ignore JSON parse error on non-JSON error body
    }
    throw new Error(message);
  }
  return (await res.json()) as T;
}

export async function fetchHealth(): Promise<HealthResponse> {
  const res = await fetch('/api/health');
  return parseJsonOrThrow<HealthResponse>(res);
}

export async function fetchPresets(): Promise<ScenarioPreset[]> {
  const res = await fetch('/api/presets');
  return parseJsonOrThrow<ScenarioPreset[]>(res);
}

export async function fetchGuardrail(): Promise<GuardrailSummary> {
  const res = await fetch('/api/court/guardrail');
  return parseJsonOrThrow<GuardrailSummary>(res);
}

export async function resetGuardrail(): Promise<GuardrailSummary> {
  const res = await fetch('/api/court/guardrail/reset', { method: 'POST' });
  return parseJsonOrThrow<GuardrailSummary>(res);
}

export async function fetchRecentCases(): Promise<CourtCaseRecord[]> {
  const res = await fetch('/api/court/cases');
  return parseJsonOrThrow<CourtCaseRecord[]>(res);
}

export async function interceptCheckout(request: InterceptRequest): Promise<InterceptResponse> {
  const res = await fetch('/api/court/intercept', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
  return parseJsonOrThrow<InterceptResponse>(res);
}

export async function defendWithText(request: DefendTextRequest): Promise<DefenseResponse> {
  const res = await fetch('/api/court/defend-text', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
  return parseJsonOrThrow<DefenseResponse>(res);
}

export async function defendWithVoice(params: {
  caseId: string;
  audioBlob: Blob;
  filename?: string;
  languageCode?: string;
  persona?: PersonaId;
  useCheatPass?: boolean;
  fallbackTranscript?: string;
}): Promise<DefenseResponse> {
  const formData = new FormData();
  formData.append('caseId', params.caseId);
  formData.append('file', params.audioBlob, params.filename ?? 'defense.webm');
  formData.append('languageCode', params.languageCode ?? 'hi-IN');
  formData.append('persona', params.persona ?? 'didi');
  formData.append('useCheatPass', String(Boolean(params.useCheatPass)));
  if (params.fallbackTranscript) {
    formData.append('fallbackTranscript', params.fallbackTranscript);
  }

  const res = await fetch('/api/court/defend-voice', {
    method: 'POST',
    body: formData,
  });
  return parseJsonOrThrow<DefenseResponse>(res);
}

export async function completeWalkout(
  caseId: string,
  stepsCompleted: number,
  options?: {
    swapLocalAlternative?: boolean;
    persona?: PersonaId;
    languageCode?: string;
  }
): Promise<WalkOutResponse> {
  const res = await fetch('/api/court/walkout', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      caseId,
      stepsCompleted,
      swapLocalAlternative: Boolean(options?.swapLocalAlternative),
      persona: options?.persona ?? 'didi',
      languageCode: options?.languageCode ?? 'hi-IN',
    }),
  });
  return parseJsonOrThrow<WalkOutResponse>(res);
}

export async function completePayment(
  caseId: string,
  paidAmountInr: number
): Promise<CompletePaymentResponse> {
  const res = await fetch('/api/court/complete-payment', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ caseId, paidAmountInr }),
  });
  return parseJsonOrThrow<CompletePaymentResponse>(res);
}

export async function fetchSupportedLanguages(): Promise<SupportedLanguage[]> {
  const res = await fetch('/api/sarvam/languages');
  return parseJsonOrThrow<SupportedLanguage[]>(res);
}

export async function localizeVerdict(params: {
  caseId?: string;
  targetLanguageCode: string;
  sourceLanguageCode?: string;
  verdictTitle?: string;
  judgeDialogue?: string;
  savedAmountInr?: number;
}): Promise<LocalizedVerdictResponse> {
  const res = await fetch('/api/court/localize-verdict', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
  return parseJsonOrThrow<LocalizedVerdictResponse>(res);
}

export async function parseCartScreenshot(
  file: File,
  options?: {
    language?: string;
    sleepHours?: number;
    hrvStressScore?: number;
    stepsToday?: number;
  }
): Promise<VisionCartParseResponse> {
  const formData = new FormData();
  formData.append('file', file);
  formData.append('language', options?.language ?? 'en-IN');
  formData.append('autoIntercept', 'false');
  if (options?.sleepHours !== undefined) {
    formData.append('sleepHours', String(options.sleepHours));
  }
  if (options?.hrvStressScore !== undefined) {
    formData.append('hrvStressScore', String(options.hrvStressScore));
  }
  if (options?.stepsToday !== undefined) {
    formData.append('stepsToday', String(options.stepsToday));
  }

  const res = await fetch('/api/vision/parse-cart', {
    method: 'POST',
    body: formData,
  });
  return parseJsonOrThrow<VisionCartParseResponse>(res);
}
