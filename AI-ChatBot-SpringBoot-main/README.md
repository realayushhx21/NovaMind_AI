# NovaMind AI

A full-stack AI Chatbot and PDF Retrieval-Augmented Generation (RAG) application built with **Java 21**, **Spring Boot 4.1.0**, **Spring AI 2.0.0**, **Spring Security + JWT**, **PostgreSQL**, **ChromaDB**, and **Ollama Embeddings**.

---

## Features

- **User Authentication & Ownership:** Registration and login with BCrypt password hashing and stateless JWT authentication (`Bearer` token). Every conversation and uploaded PDF belongs to an authenticated user.
- **Google Gemini AI Chat:** Synchronous (`POST /api/chat`) and real-time Server-Sent Events (`POST /api/chat/stream`) chat using Spring AI `ChatClient`.
- **Conversation Memory & Persistence:** Sliding-window conversation memory (`MessageWindowChatMemory`) backed by PostgreSQL via a deduplicating `PostgresChatMemoryRepository`. History persists across page refreshes and application restarts.
- **PDF RAG Pipeline:** Upload PDFs, extract text (`PagePdfDocumentReader`), split into chunks (`TokenTextSplitter`), generate embeddings locally via Ollama (`nomic-embed-text`), store/filter vectors in ChromaDB (`userId` + `sessionId` + `fileName`), and return source attribution.
- **API Rate Limiting:** In-memory Bucket4j filter limiting `/api/**` requests to 10 requests/minute per IP (`HTTP 429` when exceeded) without throttling static frontend assets.
- **Frontend UI:** Vanilla HTML, CSS, and JavaScript served from Spring Boot static resources with login/registration modal, dark/light theme, conversation rename/delete, PDF management, and sanitized Markdown rendering (`marked.js` + `DOMPurify`).

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language & Framework | Java 21, Spring Boot 4.1.0 |
| AI Integration | Spring AI 2.0.0, Google Gemini (`gemini-2.0-flash`) |
| Embeddings | Ollama (`nomic-embed-text`) |
| Vector Store | ChromaDB |
| Database | PostgreSQL, Spring Data JPA |
| Security | Spring Security, JWT (`jjwt`), BCrypt |
| Rate Limiting | Bucket4j (in-memory per IP on `/api/**`) |
| Frontend | HTML, CSS, JavaScript, `marked.js`, `DOMPurify` |
| Infrastructure | Docker Compose (PostgreSQL + ChromaDB) |

---

## Prerequisites & Local Setup

### 1. Start Supporting Services (Docker Compose)
Start PostgreSQL and ChromaDB:
```bash
docker compose up -d
```

To stop services:
```bash
docker compose down
```

### 2. Start Ollama (Host Machine, for PDF Embeddings)
```bash
ollama serve
ollama pull nomic-embed-text
```

### 3. Configure Environment Variables
Copy the configuration templates (never commit secrets):
```bash
cp src/main/resources/application.properties.example src/main/resources/application.properties
cp .env.example .env
```

Set at least `GEMINI_API_KEY` and `JWT_SECRET` (32+ characters) in your environment or `application.properties`:
```bash
export GEMINI_API_KEY="your-gemini-key"
export JWT_SECRET="your-32-char-or-longer-jwt-secret-key"
```

### 4. Build, Test, and Run
```bash
./mvnw clean test
./mvnw spring-boot:run
```
Open `http://localhost:8080` in your browser.

---

## API Overview

### Public Endpoints
| Method | Endpoint | Purpose |
|---|---|---|
| `POST` | `/api/auth/register` | Register user (`name`, `email`, `password`) and return JWT |
| `POST` | `/api/auth/login` | Authenticate user and return JWT |
| `GET` | `/actuator/health` | Application health status |

### Protected Endpoints (`Authorization: Bearer <token>`)
| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/auth/me` | Get authenticated user details |
| `POST` | `/api/chat?sessionId=...` | Synchronous Gemini chat with RAG + memory |
| `POST` | `/api/chat/stream?sessionId=...` | SSE streaming Gemini chat with RAG + memory |
| `GET` | `/api/chat/sessions` | List conversations owned by the current user |
| `GET` | `/api/chat/{sessionId}/messages` | Get ordered messages for an owned conversation |
| `PATCH` | `/api/chat/{sessionId}/rename` | Rename an owned conversation |
| `DELETE` | `/api/chat/{sessionId}` | Delete conversation, messages, and Chroma vectors |
| `GET` | `/api/documents?sessionId=...` | List uploaded PDFs for an owned conversation |
| `POST` | `/api/documents/upload` | Upload & index PDFs (`files`, `sessionId`) |
| `DELETE` | `/api/documents/{sessionId}/{fileName}` | Delete PDF from ChromaDB and PostgreSQL |

---

## Known Limitations

- **Single-Instance Rate Limiter:** Bucket4j buckets are stored in an in-memory `ConcurrentHashMap` keyed by `request.getRemoteAddr()`. This works well for single-node deployments, but limits are not shared across multiple application instances behind a load balancer.
- **Ollama Requirement for RAG:** Chatting uses the Google Gemini cloud API, while PDF ingestion and similarity search require Ollama (`nomic-embed-text`) and ChromaDB to be running.
