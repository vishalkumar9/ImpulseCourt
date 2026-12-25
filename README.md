# ImpulseCourt

A voice-first AI checkout courtroom built with **Java 21 + Spring Boot** and **Sarvam AI** to intercept impulse food and quick-commerce orders before checkout.

## Sarvam AI Products Used

All Sarvam AI integrations live in [`SarvamAiClient.java`](backend/src/main/java/com/impulsecourt/sarvam/SarvamAiClient.java):

| Product | Model | Endpoint | Purpose |
|---|---|---|---|
| **Saaras v4** | `saaras:v4` (`mode="codemix"`) | `POST https://api.sarvam.ai/speech-to-text` | Hinglish & Indian-English voice transcription |
| **Sarvam Prism** | `sarvam-prism` | `POST https://api.sarvam.ai/v2/systemone` | Calibrated `choice`, `score`, and `noul` impulse risk scoring |
| **Sarvam 105B Conversations** | `sarvam-105b-conversations` | `POST https://api.sarvam.ai/v2/chat/completions` | Hinglish courtroom prosecutor dialogue |
| **Bulbul v4 Flash** | `bulbul:v4-flash` | `POST https://api.sarvam.ai/text-to-speech` | Expressive prosecutor voice synthesis |

## Quickstart

1. Copy `.env.example` to `.env` and optionally set `SARVAM_API_KEY` (runs in offline dev fallback mode if unset).
2. Run the backend (Java 21 + Maven):
   ```bash
   cd backend
   mvn spring-boot:run
   ```
3. Server starts at `http://localhost:8080` (`GET /api/health`, `GET /api/presets`, `POST /api/court/intercept`).
