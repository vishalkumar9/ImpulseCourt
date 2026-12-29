# ImpulseCourt

A voice-first AI checkout courtroom built with **Java 21 + Spring Boot** and **Sarvam AI** to intercept impulse food and quick-commerce orders before checkout.

## Sarvam AI Products Used

All 6 Sarvam AI integrations live in [`SarvamAiClient.java`](backend/src/main/java/com/impulsecourt/sarvam/SarvamAiClient.java) (with Day 4 Vision & Localization orchestration in [`SarvamVisionService.java`](backend/src/main/java/com/impulsecourt/service/SarvamVisionService.java) and [`MayuraTranslationService.java`](backend/src/main/java/com/impulsecourt/service/MayuraTranslationService.java)):

| Product | Model | Endpoint | Purpose |
|---|---|---|---|
| **Saaras v4** | `saaras:v4` (`mode="codemix"`) | `POST https://api.sarvam.ai/speech-to-text` | Voice transcription across 12 Indian languages (Hinglish, Gujarati, Tamil, Kannada, Telugu, Bengali, Punjabi, Marathi, Malayalam, Odia, Maithili, English) |
| **Sarvam Prism** | `sarvam-prism` | `POST https://api.sarvam.ai/v2/systemone` | Calibrated `choice`, `score`, and `noul` impulse risk scoring |
| **Sarvam 105B Conversations** | `sarvam-105b-conversations` | `POST https://api.sarvam.ai/v2/chat/completions` | Multilingual courtroom dialogue for 6 distinct personas across 12 Indian languages |
| **Bulbul v4 Flash** | `bulbul:v4-flash` | `POST https://api.sarvam.ai/text-to-speech` | Expressive TTS voices for 6 personas (CA Didi, Strict Dadaji, Indian Mom, Gym & Macro Coach, Sarcastic Bestie, Walk-Out Coach) across 12 Indian languages |
| **Sarvam Vision** | `sarvam-vision` | `POST https://api.sarvam.ai/doc-ai/v1/job/parse` | Real Swiggy/Zomato/Zepto/Amazon cart screenshot OCR & structured item/fee parsing |
| **Mayura v1** | `mayura:v1` | `POST https://api.sarvam.ai/translate` | Vernacular verdict & savings localization across 11 Indian languages |

## Quickstart (Local Dev)

1. Copy `.env.example` to `.env` and optionally set `SARVAM_API_KEY` (runs in deterministic offline dev fallback mode if unset).
2. Run the backend (Java 21 + Maven):
   ```bash
   cd backend
   mvn spring-boot:run
   ```
   Backend starts at `http://localhost:8080`:
   - Health & Sarvam Catalog: `GET /api/health`, `GET /api/telemetry`, `GET /api/presets`
   - Courtroom Loop: `POST /api/court/intercept`, `POST /api/court/defend-voice`, `POST /api/court/defend-text`, `GET /api/court/guardrail`
   - Day 4 Vision Cart OCR: `POST /api/vision/parse-cart` (alias `POST /api/court/vision-cart`, multipart `file`, optional `autoIntercept=true`)
   - Day 4 Mayura Vernacular Localization: `POST /api/sarvam/translate`, `GET /api/sarvam/languages`, `POST /api/court/localize-verdict`, `GET /api/court/guardrail/localized?targetLanguage=ta-IN`
3. Run the Virtual Smartphone UI (React + Vite + Tailwind, proxies `/api` to `:8080`):
   ```bash
   cd client
   npm install
   npm run dev
   ```
   Open `http://localhost:5173` to test the Virtual Phone (**Swiggy / Zomato / Zepto / Fitbit**), browser microphone defense, 4-Layer Perjury Fact-Checker, and 1/Week Golden Cheat/Party Pass.

## Single-Container Docker & Google Cloud Run Deployment

The root [`Dockerfile`](Dockerfile) builds React `client/dist` into Spring Boot `static/` (with SPA fallback routing in [`WebConfig.java`](backend/src/main/java/com/impulsecourt/config/WebConfig.java)) so the entire app runs from a single Java 21 container on `${PORT:8080}`.

### Run Locally with Docker
```bash
docker build -t impulsecourt .
docker run -p 8080:8080 -e SARVAM_API_KEY="$SARVAM_API_KEY" impulsecourt
```

### 1-Click Deploy to Google Cloud Run
```bash
gcloud run deploy impulsecourt \
  --source . \
  --region asia-south1 \
  --allow-unauthenticated \
  --memory 1Gi \
  --set-env-vars "IMPULSECOURT_LIVE_MODE=true,H2_CONSOLE_ENABLED=false,SARVAM_API_KEY=${SARVAM_API_KEY}"
```
Once deployed, open `https://<your-service>.run.app` in Chrome, allow microphone access, and run a live voice courtroom trial end-to-end.
