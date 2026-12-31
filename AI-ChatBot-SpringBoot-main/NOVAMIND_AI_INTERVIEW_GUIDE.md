# NovaMind AI — Technical Interview Guide

This document is based on the **source code in this repository**. It does not invent APIs, classes, or services. Where Gemini, Ollama, or ChromaDB were not exercised live, that is marked **Unverified**.

**Stack actually used:** Java 21, Spring Boot 4.1.0, Spring AI 2.0.0, Spring Security + JWT (jjwt 0.12.6), BCrypt, PostgreSQL + Spring Data JPA, ChromaDB, Ollama embeddings (`nomic-embed-text`), Google Gemini (`gemini-2.0-flash`), Bucket4j 8.10.1, vanilla HTML/CSS/JS.

**Not in this project:** Redis, OpenRouter, a Dockerfile for the Spring Boot app, and a multi-node rate limiter.

---

## 1. Project overview and problem statement

**Problem:** Build a multi-user AI chat product that (a) answers questions with Google Gemini, (b) can ground answers in user-uploaded PDFs (RAG), (c) remembers conversation history across refreshes, and (d) isolates every conversation and document by authenticated user.

**What NovaMind AI is:** A single Spring Boot application that serves a static frontend (`src/main/resources/static/index.html`) and a JWT-protected REST API under `/api/**`. Chat uses Gemini in the cloud. PDF embeddings use Ollama on the host. Vectors live in ChromaDB. Users, conversations, messages, and PDF **metadata** live in PostgreSQL.

**What it is not:** A microservice fleet, a production-hardened SaaS, or a provider-agnostic LLM gateway. Chat is Gemini-only (`AppConfig.geminiClient`). Embeddings are Ollama-only (`spring.ai.model.embedding=ollama`).

**Why this design:** One deployable JAR is easy to explain in interviews. Spring AI wraps the LLM, embeddings, and vector store so the service layer talks to `ChatClient` and `VectorStore` instead of raw HTTP SDKs.

---

## 2. Architecture and project structure

```
Browser (index.html)
    |  JSON + Bearer JWT
    |  POST /api/chat/stream  (SSE: token/sources/done)
    v
RateLimitingFilter  -->  JwtAuthenticationFilter  -->  Controllers
    |                         |
    |                         v
    |                   AuthService / ChatService / RagService / ConversationService
    |                         |
    +-------------------------+
              |
    +---------+---------+------------------+
    |                   |                  |
 PostgreSQL          ChromaDB           Gemini API
 (JPA entities)    (vectors)         (ChatClient)
    |                   |
    |              Ollama embeddings
    |              (nomic-embed-text)
 Docker Compose: postgres + chroma only
```

### Repository layout (important paths)

```
AI-ChatBot-SpringBoot-main/
  pom.xml
  docker-compose.yml          # postgres:16 + chromadb/chroma:latest
  .env.example
  src/main/java/project/chatbot/
    ChatbotApplication.java
    AppConfig.java            # ChatMemory + Gemini ChatClient beans
    RateLimitingFilter.java
    controller/               # REST: Auth, Chat, Document + DTOs
    service/                  # AuthService, ChatService, RagService, ConversationService
    security/                 # JWT, UserDetails, SecurityFilterChain
    repository/               # JPA + PostgresChatMemoryRepository
    entity/                   # User, Conversation, ChatMessage, UploadedDocument
    exception/                # GlobalExceptionHandler + typed errors
  src/main/resources/
    application.properties.example
    static/index.html
  src/test/java/project/chatbot/   # 7 test classes
  src/test/resources/application.properties  # H2 in-memory
```

Runtime `application.properties` is **gitignored and not committed**. You copy it from the example (see README). Spring Boot will not pick up `application.properties.example` automatically.

---

## 3. Important classes, methods, and responsibilities

### Bootstrap and configuration

| Class | Role |
|---|---|
| `ChatbotApplication` | `@SpringBootApplication` entry point. |
| `AppConfig` | Builds `MessageWindowChatMemory` on `PostgresChatMemoryRepository` (`chatbot.memory.max-messages`, default 10) and `ChatClient` wrapping `GoogleGenAiChatModel` with a markdown system prompt. |
| `application.properties.example` | Gemini as **chat** model, Ollama as **embedding** model, Chroma client, PostgreSQL, JWT, multipart limits, actuator health. |

### HTTP layer

| Class | Role |
|---|---|
| `AuthController` | `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me`. |
| `ChatController` | Sync chat, SSE chat, list/rename/delete sessions, list messages. |
| `DocumentController` | List/upload/delete PDFs; PDF magic-byte check; filename sanitization. |
| `GlobalExceptionHandler` | Maps validation, 401 credentials, 403 ownership, 404, 409, 413, and generic 500 to `ErrorResponse`. |

### Domain services

| Class | Important methods |
|---|---|
| `AuthService` | `register` (normalize email, BCrypt, JWT), `login` (`AuthenticationManager` + JWT). |
| `ChatService` | `chat(...)` blocking Gemini call; `streamChat(...)` returns `Flux<String>` plus RAG source file names. Both call `RagService.search` then `MessageChatMemoryAdvisor`. |
| `RagService` | `ingest` (PDF → split → tag metadata → `vectorStore.add`); `search` (topK 4, threshold, user/session/file filter); `deleteDocument` / `clearDocuments` via `vectorStore.delete(Filter.Expression)`. |
| `ConversationService` | Validate session id; get-or-create owned conversation; list/rename/delete; load messages; on delete, clear Chroma then DB rows. |

### Persistence

| Class | Role |
|---|---|
| `UserEntity` / `ConversationEntity` / `ChatMessageEntity` / `UploadedDocumentEntity` | JPA tables `users`, `conversations`, `chat_messages`, `uploaded_documents`. |
| `UserRepository` | `findByEmailIgnoreCase`, `existsByEmailIgnoreCase`. |
| `ConversationRepository` | `findByUserIdOrderByUpdatedAtDesc`. |
| `ChatMessageRepository` | Ordered messages; `deleteByConversationId`. |
| `UploadedDocumentRepository` | Per conversation+user file list; unique `(conversation_id, file_name)`. |
| `PostgresChatMemoryRepository` | Spring AI `ChatMemoryRepository`. Skips messages that already have metadata `dbId` (duplicate prevention). Sets conversation title from first user message. |

### Security

| Class | Role |
|---|---|
| `SecurityConfig` | Stateless session, CSRF off, public register/login/health/static, `/api/**` authenticated, BCrypt `PasswordEncoder`, JWT filter before username/password filter, JSON 401/403. `DispatcherType.ASYNC` permitted so SSE can complete. |
| `JwtService` | HS256, claims `sub`=email, `userId`, `name`, expiry from `jwt.expiration-ms`. Secret must be ≥ 32 bytes. |
| `JwtAuthenticationFilter` | Reads `Authorization: Bearer`, loads `UserPrincipal`, sets `SecurityContext`. Invalid tokens are cleared, not thrown (request then hits 401 if the endpoint is protected). |
| `CustomUserDetailsService` | Loads user by email. |
| `UserPrincipal` | `UserDetails` with `id`, `name`, email as username, password hash, `ROLE_USER`. |
| `RateLimitingFilter` | `@Order(HIGHEST_PRECEDENCE)`, Bucket4j 10 req/min/IP on `/api/**` only, HTTP 429 JSON. |

### Frontend

Single file `src/main/resources/static/index.html`: login/register overlay, JWT in `localStorage` key `novamind_jwt_token`, `authFetch` adds Bearer, streaming parser for SSE event frames, `marked` + `DOMPurify` for Markdown.

---

## 4. Execution flow: login to AI response

1. Browser loads `GET /` or `/index.html` (permitted by `SecurityConfig`). JS checks `novamind_jwt_token`. If missing, the auth overlay is shown.
2. User submits register or login. Frontend `fetch`es `/api/auth/register` or `/api/auth/login` **without** a Bearer token (those paths are `permitAll`).
3. `RateLimitingFilter` still applies (path starts with `/api/`). Then Spring Security allows the request.
4. `AuthService.register` lowercases email, rejects duplicates with `ConflictException` (HTTP 409), encodes password with `BCryptPasswordEncoder`, saves `UserEntity`, returns `AuthResponse` with JWT. Login uses `AuthenticationManager.authenticate` then issues a JWT.
5. Frontend stores `data.token` and calls `fetchHistory()` → `GET /api/chat/sessions` with Bearer.
6. `JwtAuthenticationFilter` parses JWT, loads `UserPrincipal`, controllers receive `@AuthenticationPrincipal UserPrincipal`.
7. Frontend already has `sessionId = generateSessionId()` (`session_` + 12 random bytes hex).
8. User types a message. Default `streamingMode = true` → `POST /api/chat/stream?sessionId=...` with body `{ "message": "...", "selectedFiles": [...] }`.
9. `ChatController.streamChat` → `ChatService.streamChat`:
   - `ConversationService.getOrCreateOwnedConversation` ensures the session belongs to this user (403 if another user’s id).
   - `RagService.search` queries Chroma (or skips if `selectedFiles` is an empty list).
   - RAG hits become a **system** prompt; the user message stays the user prompt.
   - `MessageChatMemoryAdvisor` uses `ChatMemory.CONVERSATION_ID` = session id so Gemini sees prior turns.
   - `request.stream().content()` is a Reactor `Flux<String>`.
10. Controller wraps the Flux in `SseEmitter` (60s timeout): optional `event:sources`, then `event:token` per chunk, then `event:done`. Errors send `event:error`.
11. Memory advisor persists the user + assistant messages through `PostgresChatMemoryRepository.saveAll`. Rows with metadata `dbId` are skipped so window rewrites do not duplicate.
12. Frontend `getReader()` parses `\n\n` frames, concatenates `token` text, renders `DOMPurify.sanitize(marked.parse(...))`, then refreshes the sidebar via `GET /api/chat/sessions`.

Sync path is the same until step 9, then `request.call().chatResponse()` and `ChatResponse` JSON (`message`, tokens, timestamps).

---

## 5. REST APIs (actual)

Base URL: `http://localhost:8080`. Protected routes need `Authorization: Bearer <jwt>`.

Error body shape from `ErrorResponse` / security entry point:

```json
{ "status": 401, "error": "Unauthorized: valid authentication token required", "path": "/api/chat/sessions", "timestamp": "..." }
```

### Public

**POST `/api/auth/register`** — 201

Request: `{ "name": "Alice", "email": "alice@example.com", "password": "secret123" }`  
Constraints (`RegisterRequest`): name 2–100, email valid max 180, password 6–100.

Response: `{ "token": "<jwt>", "userId": 1, "name": "Alice", "email": "alice@example.com" }`

Duplicate email → **409** `"An account with this email already exists."`

**POST `/api/auth/login`** — 200  
Request: `{ "email": "alice@example.com", "password": "secret123" }`  
Wrong password → **401** `"Invalid email or password."`

**GET `/actuator/health`** — public (details never shown).

### Protected — auth

**GET `/api/auth/me`** — `{ "userId": 1, "name": "Alice", "email": "alice@example.com" }`

### Protected — chat

**POST `/api/chat?sessionId={id}`**  
Body: `{ "message": "What is Spring AI?", "selectedFiles": ["notes.pdf"] }`  
`message` required, max 5000 chars (`ChatRequest`).

Response (`ChatResponse`):

```json
{
  "message": "...",
  "sessionId": "session_ab...",
  "requestTime": "...",
  "responseTime": "...",
  "promptTokens": 0,
  "completionTokens": 0,
  "totalTokens": 0
}
```

Token fields come from Gemini usage metadata when present; tests mock them as zeros if unused.

**POST `/api/chat/stream?sessionId={id}`**  
`Content-Type: application/json`, response `text/event-stream`.

```
event:sources
data:{"sources":["notes.pdf"]}

event:token
data:{"text":"Hello "}

event:token
data:{"text":"world!"}

event:done
data:{"done":true}
```

`sources` is omitted when RAG finds no files. Failure: `event:error` with `{ "error": "Failed to generate AI response. Please try again." }`.

**GET `/api/chat/sessions`** — `[ { "sessionId": "...", "title": "...", "lastTime": "..." } ]`  
Untitled conversations become `"New conversation"`.

**GET `/api/chat/{sessionId}/messages`** — `[ { "id": 1, "role": "user"|"assistant", "content": "...", "timestamp": "..." } ]`

**PATCH `/api/chat/{sessionId}/rename`** — body `{ "title": "My chat" }` (max 120). **200** empty body.

**DELETE `/api/chat/{sessionId}`** — **204**. Also deletes messages, uploaded-document rows, and Chroma vectors for that user+session if documents existed.

Wrong owner → **403**. Missing conversation on get/delete/rename → **404**. Blank `sessionId` → **400**.

### Protected — documents

**GET `/api/documents?sessionId=`** — JSON array of file name strings. Unknown session owned by nobody → `[]`. Other user’s session → **403**.

**POST `/api/documents/upload`** — `multipart/form-data` fields `files`, `sessionId`.  
Success **200** text: `Uploaded: a.pdf` (and optional `Failed: ...` lines). All fail → **400**. Non-PDF (extension or missing `%PDF-` header) marked failed.

Limits from config: 10MB per file, 25MB per request → **413** `"Uploaded file exceeds maximum allowed size."`

**DELETE `/api/documents/{sessionId}/{fileName}`** — **200** text `Deleted: notes.pdf`. Missing → **404**.

Unauthenticated `/api/**` → **401**.

---

## 6. PostgreSQL design

Hibernate `ddl-auto=update` (example config). Tests use H2 `create-drop`.

```
users (1) ----< conversations (1) ----< chat_messages
                |                    ----< uploaded_documents
                +---- (also uploaded_documents.user_id)
```

**users** (`UserEntity`): `id` identity, `name`, unique `email`, `password_hash`, `created_at`.

**conversations** (`ConversationEntity`): `id` VARCHAR(80) **client-generated** (`session_...`), `user_id` FK, `title`, `created_at`, `updated_at`. Index `(user_id, updated_at)`.

**chat_messages** (`ChatMessageEntity`): `id`, `conversation_id` FK, `role`, `content` TEXT, `timestamp`. Index `(conversation_id, timestamp)`. No FK from messages to users; ownership is via conversation.

**uploaded_documents** (`UploadedDocumentEntity`): `id`, `conversation_id`, `user_id`, `file_name`, `uploaded_at`. Unique `(conversation_id, file_name)`. **PDF bytes are not stored in Postgres** — only the name. Vectors live in Chroma.

Why client-generated conversation ids? The SPA creates `sessionId` before the first API call so upload and chat share one id without a “create session” round-trip.

---

## 7. Spring Boot, Java, and Spring AI concepts in *this* code

- **Java 21** (`pom.xml` `java.version`). Records: `ChatService.StreamChatResult`.
- **Spring MVC** (not WebFlux app): `spring-boot-starter-webmvc`. SSE still uses `SseEmitter` + Reactor `Flux` from Spring AI.
- **Constructor injection** everywhere (no `@Autowired` on fields in production code).
- **Validation:** `@Valid` + Jakarta annotations on DTOs; `GlobalExceptionHandler.handleMethodArgumentNotValid`.
- **JPA:** LAZY `@ManyToOne`; `open-in-view=false` so lazy loads must happen inside `@Transactional` (document list is `@Transactional(readOnly = true)`).
- **Spring Security 6/Boot 4:** `SecurityFilterChain`, lambda DSL, stateless JWT.
- **Spring AI 2.0.0 BOM:**
  - `ChatClient` fluent API (`prompt().user().system().advisors().call()/stream()`).
  - `MessageChatMemoryAdvisor` + `MessageWindowChatMemory`.
  - `GoogleGenAiChatModel` auto-configured from `spring.ai.model.chat=google-genai`.
  - `EmbeddingModel` auto-configured from `spring.ai.model.embedding=ollama`.
  - `VectorStore` from `spring-ai-starter-vector-store-chroma`.
  - `PagePdfDocumentReader`, `TokenTextSplitter`, `SearchRequest`, `FilterExpressionBuilder`.
- **Tests** mock `GoogleGenAiChatModel`, `EmbeddingModel`, and `VectorStore` so CI does not need Gemini/Ollama/Chroma.

---

## 8. Gemini integration and LLM concepts

**Configured in** `application.properties.example`:

- `spring.ai.model.chat=google-genai`
- `spring.ai.google.genai.api-key=${GEMINI_API_KEY}`
- `spring.ai.google.genai.chat.options.model=${GEMINI_MODEL:gemini-2.0-flash}`

**Wired in** `AppConfig.geminiClient(GoogleGenAiChatModel model)`.

**Used in** `ChatService` only — there is no second LLM provider.

Interview talking points tied to this code:

| Concept | How NovaMind uses it |
|---|---|
| System vs user prompt | Default system prompt in `AppConfig`; RAG **replaces** system text with context + instructions in `buildRagSystemPrompt`. |
| Temperature / decoding | Not customized in Java; model default from Spring AI Gemini starter. |
| Tokens | `ChatResponse` metadata `getUsage()` mapped in `toChatResult`. Streaming path does **not** return token counts to the client. |
| Hallucination | RAG prompt says: if context lacks the answer, say so. Not a guarantee. |
| Context window | Chat memory window default **10 messages** (`chatbot.memory.max-messages`). Full history remains in Postgres for the UI. |
| Streaming | Token Flux → SSE. Reduces time-to-first-token vs waiting for `call()`. |

**Unverified:** A real Gemini API call was not part of the documented test run (model is mocked).

---

## 9. RAG pipeline (as implemented)

```
PDF MultipartFile
  → DocumentController: sanitize name, require .pdf and "%PDF-" magic
  → RagService.ingest:
       PagePdfDocumentReader.read()
       TokenTextSplitter (chunk 512, min chars 50, max 10000 chunks)
       metadata userId, sessionId, fileName
       vectorStore.add(chunks)   // embeddings via Ollama auto-config
  → UploadedDocumentEntity saved if filename new for that conversation
```

**Query path** (`ChatService` → `RagService.search`):

1. If `selectedFiles != null && selectedFiles.isEmpty()` → **no search** (user unchecked every file). `null` means “do not restrict by filename”.
2. Else `SearchRequest`: query = user message, `topK(4)`, `similarityThreshold` (default 0.5), filter `userId AND sessionId` and optional `fileName IN (...)`.
3. Chunk texts concatenated into the Gemini system prompt.
4. `getSourceFiles` distinct `fileName` metadata → SSE `sources` event (streaming only; sync `ChatResponse` has **no** sources field).

**Delete:** `vectorStore.delete(filter)` by userId+sessionId+fileName, then JPA delete. Conversation delete calls `clearDocuments` then deletes DB rows.

**Why Ollama locally for embeddings?** Chat can stay on Gemini cloud; PDF vectors stay off Google’s embedding API. Trade-off: Ollama must be running or ingest/search fail.

**Unverified live:** Ollama + Chroma ingest. Tests mock `VectorStore` and only assert non-PDF rejection plus search-filter unit tests.

---

## 10. JWT, BCrypt, Spring Security, ownership

**Password:** `SecurityConfig.passwordEncoder()` is `BCryptPasswordEncoder`. Stored in `users.password_hash`. Login compares via `AuthenticationManager` + `UserPrincipal.getPassword()`.

**JWT:** `JwtService.generateToken` — subject email, claims `userId` and `name`, HMAC-SHA key from `jwt.secret`. Default example secret is a **dev placeholder**.

**Filter order:** `RateLimitingFilter` (servlet, highest precedence) → Spring Security → `JwtAuthenticationFilter` → controller.

**Public vs protected:** Only `POST /api/auth/register`, `POST /api/auth/login`, `GET /`, `/index.html`, `/favicon.ico`, `/actuator/health` are public. **All other `/api/**` require authentication.**

**Ownership:** Conversations have `user_id`. `getOrCreateOwnedConversation` / `getOwnedConversation` compare `existing.getUser().getId()` to `principal.getId()`. Mismatch → `AccessDeniedException` → HTTP 403. Session lists use `findByUserIdOrderByUpdatedAtDesc` so Bob never sees Alice’s ids. Document list/upload/delete use the same checks.

**Why not look up userId from the JWT claim alone?** The filter loads the user from the database (`CustomUserDetailsService`). Deleted users cannot keep using an old token (load fails → unauthenticated → 401).

---

## 11. SSE streaming and Bucket4j

### SSE

- Producer: `ChatController.streamChat`, `SseEmitter` 60_000 ms, `produces = TEXT_EVENT_STREAM_VALUE`.
- Events: `sources`, `token`, `done`, `error` with JSON `data`.
- Subscription disposed on completion, timeout, and error.
- Security: `.dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()` so the async dispatch of the emitter is not rejected as unauthenticated.
- Consumer: `sendStreaming` in `index.html` — `res.body.getReader()`, split on `\n\n`, parse `event:` and `data:` lines, `JSON.parse`.

**Interview trap:** This is **not** WebSocket. It is HTTP request/response with `text/event-stream`. The browser uses `fetch` + ReadableStream, not `EventSource`, because `EventSource` cannot set `Authorization` headers or POST a JSON body.

### Bucket4j

`RateLimitingFilter`:

- Bandwidth capacity 10, greedy refill 10 per minute.
- Key: `request.getRemoteAddr()` (not `X-Forwarded-For`).
- `shouldNotFilter` if URI does not start with `/api/` — static assets unlimited.
- Over limit: status 429, JSON error.
- Storage: `ConcurrentHashMap<String, Bucket>` **in this JVM only**.

README already states this will not share limits across multiple app instances.

Unit test: `RateLimitingFilterTest` (plain Mockito-free servlet mocks) — 15 hits to `/index.html` stay 200; 11th `/api/chat/sessions` is 429.

---

## 12. Docker and configuration

`docker-compose.yml` starts **only**:

- `chromadb/chroma:latest` on host **8000**
- `postgres:16` on **5432**, db `chatbotdb`, user/password from `DB_USERNAME`/`DB_PASSWORD` (defaults `chatbot` / `chatbot123`)

**Not composed:** Ollama, Redis, the Spring Boot app.

`.env.example`: `GEMINI_API_KEY`, `GEMINI_MODEL`, `JWT_SECRET`, `JWT_EXPIRATION_MS`, `DB_*`, `CHROMA_*`, `OLLAMA_BASE_URL`, `OLLAMA_EMBEDDING_MODEL`.

Local run (from README): `docker compose up -d`, `ollama serve` + `ollama pull nomic-embed-text`, copy properties/env, `./mvnw spring-boot:run`, open `http://localhost:8080`.

Tests (`src/test/resources/application.properties`): H2, dummy Gemini key, Chroma initialize-schema **false**, JWT test secret, `chatbot.memory.max-messages=4`.

CI: `.github/workflows/ci.yml` — JDK 21 Temurin, `./mvnw clean test` on `main` pushes/PRs.

---

## 13. Code snippets to memorize

### BCrypt + JWT issue (`AuthService`)

```java
UserEntity saved = userRepository.save(user); // password already passwordEncoder.encode(...)
String token = jwtService.generateToken(saved);
```

### Ownership (`ConversationService`)

```java
if (!existing.getUser().getId().equals(userId)) {
    throw new AccessDeniedException("You do not have access to this conversation.");
}
```

### Duplicate-safe memory (`PostgresChatMemoryRepository.saveAll`)

```java
if (message.getMetadata() != null && message.getMetadata().containsKey("dbId")) {
    continue;
}
```

Loaded messages are rebuilt with `metadata dbId = entity.getId()`, so the advisor can pass the window back without inserting copies.

### RAG skip when all files unchecked (`RagService`)

```java
if (selectedFiles != null && selectedFiles.isEmpty()) {
    return List.of();
}
```

### Bucket4j limit (`RateLimitingFilter`)

```java
Bandwidth.builder().capacity(10).refillGreedy(10, Duration.ofMinutes(1)).build();
```

### SSE event (`ChatController`)

```java
emitter.send(SseEmitter.event().name("token").data(Map.of("text", token)));
```

---

## 14. Common errors, debugging, troubleshooting

| Symptom | Likely cause in this project |
|---|---|
| App starts without DB/AI beans / wrong defaults | You did not copy `application.properties.example` → `application.properties`. Spring ignores the `.example` file. |
| 401 on chat | Missing/expired/invalid Bearer; JWT secret mismatch between issue and verify. |
| 403 on chat | `sessionId` belongs to another user. Frontend must generate a new id per user after login (`resetChat` does this). |
| 409 on register | Email already exists (case-insensitive). |
| 429 | More than 10 `/api/**` calls in a minute from that IP (login+register count). Tests use distinct `remoteAddr` values to avoid this. |
| PDF upload 400 | Not `%PDF-` or empty file. |
| RAG answers ignore PDF | Ollama down, Chroma down, threshold 0.5 too high, empty `selectedFiles`, or embedding model not pulled. **Unverified live.** |
| SSE dies at 60s | `SseEmitter` timeout and `spring.mvc.async.request-timeout=60000`. |
| Tests fail to compile `ChatOptions` vs `GoogleGenAiChatOptions` | Mockito infers `getOptions()` return type as `GoogleGenAiChatOptions`. Tests now mock that type. |
| `mvn test` “release 21 not supported” | `JAVA_HOME` pointing at JDK 20. Use Temurin 21. |
| LazyInitializationException | Accessing `conversation.getUser()` outside a transaction (`open-in-view=false`). Keep work in `@Transactional` services. |
| Duplicate chat rows | Broken `dbId` metadata path in `PostgresChatMemoryRepository`. |
| Frontend Markdown XSS | Mitigated by `DOMPurify` after `marked.parse`. CDN must load; fallback is escaped text. |

---

## 15. Limitations and trade-offs

1. **Single-node rate limit** — in-memory map; load-balanced replicas each allow 10/min.
2. **IP spoofing / NAT** — uses `RemoteAddr` only; many users behind one NAT share a bucket; proxies need trusted forwarded headers (not implemented).
3. **No Redis / OpenRouter** — intentional current design, not an unfinished extra module in the repo.
4. **Gemini + Ollama split brain** — chat fails if Gemini key missing; RAG fails if Ollama/Chroma missing. Chat without PDFs can still work if Chroma search returns empty (if the vector store client is up).
5. **No PDF bytes in Postgres** — cannot re-embed after wiping Chroma without re-upload.
6. **Sync `ChatResponse` has no source list** — only SSE sends `sources`.
7. **CSRF disabled** — acceptable for Bearer SPA; cookies are not used for auth.
8. **`ddl-auto=update`** — interview-honest: fine for a student project, not a migration strategy.
9. **Chroma image `latest`** — unreproducible versions.
10. **CDN scripts** — marked/DOMPurify require network in the browser.
11. **ChatServiceTest** is weak: it only verifies RAG is invoked, then expects Gemini mock to throw.
12. **Memory window vs UI history** — advisor may only send last N messages to Gemini; `GET .../messages` returns all rows.

---

## 16. Interview scripts

### 30 seconds

NovaMind AI is a Spring Boot 4 chatbot. Users register and log in with BCrypt and JWT. Chat goes to Google Gemini through Spring AI `ChatClient`, with optional RAG: PDFs are chunked, embedded with local Ollama, stored in Chroma, and filtered by user and session. History is PostgreSQL-backed chat memory with duplicate suppression. The UI is a static page using SSE for token streaming, and `/api/**` is rate-limited to 10 requests per minute per IP with Bucket4j.

### 1 minute

I built a single-process full-stack app: Java 21, Spring MVC, JPA, Security. The SPA stores a JWT and calls REST. Stateless security loads the user from the token, then every conversation and document is checked against `user_id` so one account cannot read another’s session. For each prompt I resolve or create the conversation, run a metadata-filtered similarity search (or skip it if the user deselects files), inject chunks as the system prompt, and call Gemini with `MessageChatMemoryAdvisor`. Streaming uses `SseEmitter` events `token`/`done`/`sources`. PDFs never sit as blobs in Postgres—only filenames—while vectors live in Chroma. Rate limiting is a servlet filter, not a gateway.

### 3 minutes

Start with the user problem: multi-user AI chat plus private PDFs. I kept one Spring Boot app so the interview story is a clear request path, not a mesh of services.

On login, `AuthService` authenticates with Spring Security and `JwtService` signs HS256 tokens with email, userId, and name. `JwtAuthenticationFilter` restores `UserPrincipal`. `ConversationService` is the tenancy boundary: session ids are created in the browser, stored as the conversation primary key, and rejected with 403 if the owner differs.

Chat has two transports, one service. `ChatService` always RAG-searches first. `RagService` uses Spring AI’s PDF reader and token splitter, tags `userId`/`sessionId`/`fileName`, and writes to `VectorStore`. Search is `topK=4` with a similarity threshold. Empty `selectedFiles` means “don’t use docs.” Gemini is only the chat model; embeddings are Ollama so vectorization can run offline.

Memory is the subtle part. `MessageWindowChatMemory` would normally rewrite the window and duplicate rows. `PostgresChatMemoryRepository` stamps `dbId` on load and skips those messages on save, so PostgreSQL keeps full history for the UI while the model still sees a sliding window.

Streaming is SSE over POST because we need a JSON body and an Authorization header—`EventSource` cannot do that. Bucket4j sits in `RateLimitingFilter` at highest precedence, 10 greedy tokens per minute per IP, `/api` only, 429 JSON, in-memory on purpose for a single instance.

I would tell the interviewer what I did **not** over-engineer: no Redis, no OpenRouter, no Kubernetes. Tests mock Gemini, embeddings, and Chroma. Live RAG depends on Docker Compose Postgres+Chroma plus host Ollama.

---

## 17. Interview questions and answers (60+)

Answers cite this repo. Follow-ups are the hard ones interviewers actually ask.

### Beginner

**1. What is Spring Boot?**  
Opinionated Spring: auto-config, embedded Tomcat, starter dependencies. This app is `ChatbotApplication` with starters for webmvc, security, JPA, actuator, and Spring AI.

**2. Why Java 21?**  
`pom.xml` sets `java.version` 21. Records (`StreamChatResult`) and modern language features; Boot 4.1 expects it.

**3. MVC vs the frontend?**  
Controllers return JSON or SSE. The “view” is static `index.html` served by Spring, not Thymeleaf.

**4. What is a REST API here?**  
Resource-oriented HTTP: `/api/auth`, `/api/chat`, `/api/documents` with JSON/multipart and standard status codes.

**5. GET vs POST vs PATCH vs DELETE in this app?**  
GET sessions/messages/documents/me; POST register/login/chat/upload; PATCH rename; DELETE conversation or document.

**6. What does `@RestController` do?**  
`@Controller` + `@ResponseBody`. `AuthController` methods return DTOs serialized as JSON.

**7. What is dependency injection?**  
Spring constructs `ChatService` with `ChatClient`, `ChatMemory`, `RagService`, `ConversationService` via the constructor.

**8. `@Service` vs `@Repository` vs `@Component`?**  
Stereotype aliases of `@Component`. Repositories extend `JpaRepository` (proxies). `PostgresChatMemoryRepository` is `@Component` implementing a Spring AI interface. `RateLimitingFilter` is `@Component` + `OncePerRequestFilter`.

**9. What is JPA?**  
Maps `UserEntity` etc. to tables. Hibernate is the provider (`PostgreSQLDialect` in example config).

**10. Entity vs table?**  
`@Entity` / `@Table(name = "users")`. Column `password_hash` is the field `passwordHash`.

**11. What is a primary key here?**  
Users/messages/docs: generated `Long`. Conversations: client `String` id.

**12. What is BCrypt?**  
Adaptive hash. `BCryptPasswordEncoder.encode` at register; tests assert hash starts with `$2` and is not plaintext.

**13. What is JWT?**  
Signed JSON claims. Here: subject email, `userId`, `name`, exp. Verified with the same secret in `JwtService`.

**14. Stateless security?**  
`SessionCreationPolicy.STATELESS` — no HTTP session. Each request carries Bearer JWT.

**15. What is RAG in one sentence?**  
Retrieve PDF chunks from Chroma, stuff them into Gemini’s system prompt, then generate.

**16. What is an embedding?**  
Numeric vector for text. Produced by Ollama `nomic-embed-text` when `vectorStore.add` / `similaritySearch` run.

**17. What is ChromaDB?**  
Vector database. Docker service port 8000; collection `chatbot-docs`.

**18. Why Docker Compose?**  
Run Postgres and Chroma without installing them natively. Not used for the Java process or Ollama.

**19. What is SSE?**  
Server-Sent Events: named events over HTTP. `SseEmitter` in `ChatController`.

**20. What is rate limiting?**  
Cap 10 `/api` requests per IP per minute via Bucket4j; extra calls get 429.

### Intermediate

**21. Filter vs interceptor vs controller advice?**  
`RateLimitingFilter` and `JwtAuthenticationFilter` wrap the servlet request (even anonymous). `@RestControllerAdvice` (`GlobalExceptionHandler`) runs after a controller/service throws.

**22. Why CSRF disabled?**  
Bearer tokens in `Authorization`, not cookies. CSRF targets cookie-authenticated browsers. SPA from the same origin uses `fetch` with JSON.

**23. How does `AuthenticationManager` login work?**  
`AuthService.login` builds `UsernamePasswordAuthenticationToken(email, rawPassword)`. Default Dao auth uses `CustomUserDetailsService` + BCrypt `matches`.

**24. Why `permitAll` on ASYNC dispatcher types?**  
SSE completes on an async dispatch. Without that matcher, Security could 401 the async cycle even after the original POST was authenticated.

**25. How is ownership enforced if JWT already has userId?**  
JWT identifies the caller. Ownership compares conversation `user_id` to `principal.getId()`. A valid token cannot pass another user’s `sessionId`.

**26. Why lazy `ManyToOne`?**  
Avoid loading user/conversation graphs always. Requires `@Transactional` because `open-in-view=false`.

**27. Difference between `getOrCreateOwnedConversation` and `getOwnedConversation`?**  
First creates if missing (chat/upload). Second 404s if missing (delete document, rename, get messages).

**28. Why `selectedFiles` empty vs null?**  
Empty list: user opted out of RAG (`RagService` returns immediately). Null: no filename IN-filter; still search all docs in that session.

**29. How are filenames sanitized?**  
`DocumentController.sanitizeFilename` strips path segments (`\`/`/`) to prevent traversal in the name stored/metadata.

**30. Why check `%PDF-` not just content-type?**  
Clients can lie about MIME. Magic bytes reduce non-PDF uploads.

**31. `TokenTextSplitter` parameters?**  
Chunk size 512 tokens, min 50 chars, min embed length 50, max 10000 chunks, keep separators. Interview: smaller chunks = more precise retrieval, more embeddings.

**32. Similarity threshold 0.5?**  
`SearchRequest.similarityThreshold`. Below-score neighbors dropped. Too high → empty RAG; too low → noisy context.

**33. How does `FilterExpressionBuilder` protect tenancy?**  
Equality on `userId` and `sessionId` (strings in metadata). Prevents retrieving another user’s vectors even in one Chroma collection.

**34. Why store `userId` as String in metadata?**  
Chroma/Spring AI filter APIs treat metadata values as objects; the code consistently uses `String.valueOf(userId)`.

**35. MessageWindowChatMemory vs full history?**  
Window limits **model** context (`max-messages`). UI uses `ChatMessageRepository.findByConversationIdOrderByTimestampAscIdAsc` for **all** rows.

**36. How are conversation titles set?**  
First non-blank user message, truncated to 40 chars + `...`, in `PostgresChatMemoryRepository.saveAll`. User can PATCH rename later.

**37. Why `plusNanos(1)` on timestamps when saving a batch?**  
Keeps order stable when several messages share the same millisecond clock.

**38. ChatClient advisors?**  
`MessageChatMemoryAdvisor` injects history. Conversation id passed as advisor param `ChatMemory.CONVERSATION_ID`.

**39. Blocking vs streaming ChatClient?**  
`call().chatResponse()` vs `stream().content()`. Same RAG/memory setup.

**40. Why Flux if the app is servlet-based?**  
Spring AI’s streaming API is Reactive. The MVC adapter subscribes and forwards to `SseEmitter`.

**41. How does the frontend parse SSE without EventSource?**  
Manual framing: buffer until `\n\n`, read `event:` name and `data:` JSON.

**42. Why DOMPurify after marked?**  
`marked.parse` emits HTML. Unsanitized Markdown could include `<script>`. `renderMarkdownSafe` sanitizes.

**43. Actuator exposure?**  
Only `health`, `show-details=never`. Do not claim metrics/prometheus unless asked hypothetically.

**44. Validation 400 message for blank chat?**  
`ChatRequest` `@NotBlank` message `"Message cannot be blank"` — asserted in `ChatAndDocumentFlowIntegrationTest`.

**45. Multipart field names?**  
`files` and `sessionId` — must match `@RequestParam` in `DocumentController.upload`.

### Advanced / system design of *this* codebase

**46. Why not store embeddings in Postgres?**  
Separation: relational data vs vector ANN search. Chroma is the vector store starter already on the classpath. Trade-off: two systems to operate; no PDF bytes to rebuild the index.

**47. Failure mode if Chroma is down during chat?**  
`vectorStore.similaritySearch` throws → `GlobalExceptionHandler` 500 `"An unexpected server error occurred."` Chat does not currently catch and fall back to no-RAG except when search returns empty.

**48. Failure mode if Ollama is down during upload?**  
`vectorStore.add` needs embeddings → catch in upload loop, file listed under `Failed:`.

**49. Is the rate limiter on the security chain?**  
It is a servlet `OncePerRequestFilter` `@Component`, not added inside `SecurityFilterChain`. It still runs for all dispatcher types that match, before controllers. Unit-tested in isolation, not with `MockMvc` + Spring Security together.

**50. Could an attacker brute-force login?**  
10 attempts/min/IP helps. Distributed attackers / IPv6 rotation are not addressed. No account lockout.

**51. JWT in localStorage XSS risk?**  
If XSS runs, token can be stolen. Mitigations in this app: DOMPurify, no cookie auth. HttpOnly cookies are **not** used (would need CSRF strategy). Honest answer: student-project trade-off.

**52. Race on duplicate PDF upload?**  
`existsByConversationIdAndFileName` then save. Unique constraint `uk_doc_conv_filename` is the DB backstop. Re-ingest still **adds more vectors** in Chroma (no delete-before-reupload).

**53. Delete PDF vs leftover vectors?**  
`deleteDocument` filters user+session+fileName. If metadata mismatched, vectors could remain. Conversation delete uses `clearDocuments` for the whole session.

**54. `findConversationIds` on memory repo lists ALL conversations.**  
Implemented for `ChatMemoryRepository` SPI. HTTP APIs never expose it; they use user-scoped `ConversationRepository`. Mention if asked about accidental data leaks in unused SPI methods.

**55. Why mock three beans in `@SpringBootTest`?**  
Auto-config would otherwise try to connect to Gemini, Ollama, Chroma at context startup.

**56. `ChatAndDocumentFlowIntegrationTest` RAG history assertion?**  
Mocked search returns a document with `SECRET_PDF_CHUNK_CONTENT`. Saved DB messages must be the user question + model answer only — retrieved chunks must not be stored as chat messages.

**57. Streaming test?**  
Mocks `googleGenAiChatModel.stream` as `Flux` of two `ChatResponse`s. After `asyncDispatch`, body contains `event:token`, both chunks, `event:done`, and two persisted messages concatenated `"Hello world!"`.

**58. Memory test and `max-messages=4`?**  
Adds 6 messages. Asserts 6 rows in DB (full history, no window wipe/duplication). Also asserts `chatMemory.get` size 6. If a future Spring AI window **deletes** then rewrites without `dbId`, this test fails — that is the contract you are defending.

**59. Why greedy refill?**  
`refillGreedy(10, 1 minute)` restores tokens continuously, not one burst per minute. Burst of 10 is still possible after idle.

**60. Horizontal scale?**  
JWT is stateless (good). Rate limit and in-memory buckets are not shared (bad). Chroma/Postgres are external (good). Session ids are client-generated (good). No sticky sessions required.

**61. Prompt injection via PDF?**  
Chunks are placed in the system prompt. A malicious PDF can instruct the model. No extra isolation layer. Honest limitation.

**62. Why system prompt for RAG not user prompt?**  
Keeps retrieved text in the assistant’s instruction channel; user message stays the question. Still injectable, but cleaner for memory (user message stored is only the question — proven by the SECRET_PDF test).

**63. Threading of SSE subscribe?**  
`Flux.subscribe` from the request thread; emission may come from reactor threads. `SseEmitter` is designed for that. Timeout disposes the `Disposable`.

**64. `GlobalExceptionHandler` vs Security 401?**  
Unauthenticated endpoints never reach the controller; `authenticationEntryPoint` writes JSON. `BadCredentialsException` during login **does** hit the handler (controller/auth manager). Two paths, same JSON shape.

**65. Could `handleAllExceptions` swallow AccessDenied?**  
There is a dedicated `@ExceptionHandler(AccessDeniedException.class)` which is more specific than `Exception`. 403 is preserved.

**66. Why Spring AI instead of Google’s Java SDK?**  
One programming model for Gemini, Ollama embeddings, Chroma, PDF, advisors. Cost: version coupling (the `GoogleGenAiChatOptions` mock compile issue).

**67. What is `nomic-embed-text`?**  
Embedding model pulled in Ollama. Dimension must match what Chroma collection was created with. Changing models without a new collection breaks search. **Unverified in live run.**

**68. Why topK=4?**  
Fixed in `RagService.search`. Balances context size vs noise. Not configurable except by code.

**69. File download API?**  
None. PDFs are not stored. You cannot implement download without adding blob storage.

**70. Roles?**  
Only `ROLE_USER`. No admin API.

**71. CORS?**  
Not configured. Same-origin static page + API on 8080. A separate React host would need CORS — **not in this repo**.

**72. Idempotent chat POST?**  
Not idempotent. Each POST is a new turn stored in memory.

**73. How would you add Redis without rewriting the app? (hypothetical — not implemented)**  
Bucket4j has Redis backends; you’d share buckets by IP. Interviewers like that you know the current map is the bottleneck.

**74. How would you add OpenRouter? (hypothetical — not implemented)**  
New `ChatClient` bean / Spring AI model starter, not present. Do not claim it.

**75. Transaction around upload + ingest?**  
`upload` is `@Transactional`. Long embedding calls inside a transaction hold a DB connection. Real production smell; acceptable to admit.

**76. Timezones?**  
Postgres Compose `TZ=UTC`; JDBC URL `TimeZone=UTC`; plugin JVM `Asia/Kolkata`. Timestamps are `LocalDateTime` (no zone). Discuss clock skew if asked.

**77. `spring.mvc.problemdetails.enabled=false`?**  
RFC 7807 problem JSON is off so `ErrorResponse` stays consistent for the SPA (`data.error`).

**78. Health check vs readiness of Chroma/Ollama?**  
Actuator health is the app only. Compose services have no healthchecks in YAML.

**79. Security of default JWT secret and DB password?**  
Dev defaults in example files. Production must use env vars. Never commit real keys (`.gitignore` has `.env` and `application.properties`).

**80. Explain the 3-layer call for one streaming question.**  
`index.html sendStreaming` → `ChatController.streamChat` → `ChatService.streamChat` → `ConversationService` + `RagService` + `ChatClient.stream` → `PostgresChatMemoryRepository` on advisor save → SSE back to `processEventFrame`.

### Rapid-fire follow-ups (stay honest)

**F1. Did you train the model?** No. Gemini inference + local embeddings.

**F2. Fine-tuning?** Not in this project.

**F3. Hybrid search?** No. Dense similarity only.

**F4. Reranker?** No. topK 4 only.

**F5. Citation highlighting in PDF pages?** Only filename chips from metadata, and only on the stream path.

**F6. Multi-tenancy isolation in one Chroma collection?** Metadata filters, not separate collections per user.

**F7. Encryption at rest?** Not application-level.

**F8. Refresh tokens?** No. Single JWT, default 86400000 ms (24h).

**F9. Email verification?** No.

**F10. Pagination of messages?** No. Full list.

**F11. WebSocket alternative?** Not implemented; SSE chosen for one-way token push.

**F12. Kubernetes?** Not in repo.

**F13. Your personal commits vs template?** This guide describes **repository code**. Do not invent personal features. If you added tests/docs after cloning, say that explicitly in the interview.

---

## How to practice

1. Draw the architecture from memory, then check section 2.
2. Walk `/api/chat/stream` on a whiteboard with class names.
3. Explain `dbId` duplicate prevention without notes.
4. Contrast mocked tests vs unverified Gemini/Ollama/Chroma.
5. Recite the 30s / 1min pitches until they sound like you, not a script.
)
