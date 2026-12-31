# NovaMind_AI
# NovaMind AI 🤖
### RAG-Based Intelligent Document Chatbot

NovaMind AI is a full-stack, AI-powered document intelligence platform that enables users to interact with their PDF documents through natural-language conversations.

Built using Java Spring Boot and Retrieval-Augmented Generation (RAG), the application extracts information from uploaded documents, converts the content into vector embeddings, retrieves relevant context and uses Google Gemini to generate context-aware responses.

Instead of relying only on the knowledge stored within a language model, NovaMind AI grounds responses in relevant document content, making document-based information retrieval more interactive and efficient.

---

## 🚀 Key Features

### 1. Intelligent Document Processing
- Upload PDF documents through the application.
- Extract textual content using PDF processing components.
- Split extracted content into manageable token-based chunks.
- Generate vector embeddings using Ollama's `nomic-embed-text` model.
- Store document embeddings in ChromaDB.
- Maintain document metadata for retrieval and filtering.

### 2. Retrieval-Augmented Generation (RAG)

Implemented a complete RAG pipeline to enable document-grounded question answering.

**RAG workflow:**

1. User uploads a PDF document.
2. The application extracts its textual content.
3. Extracted content is divided into smaller chunks.
4. Ollama generates vector embeddings for the chunks.
5. Embeddings and associated metadata are stored in ChromaDB.
6. When a user asks a question, the application generates a relevant query representation.
7. ChromaDB performs similarity-based retrieval.
8. Relevant document chunks are added to the language model's context.
9. Google Gemini generates a response using the retrieved information.

### 3. AI-Powered Conversational Interface
- Natural-language question answering over uploaded documents.
- Google Gemini integration for AI-generated responses.
- Context-aware responses using retrieved document information.
- Support for follow-up questions through conversation memory.
- Source document information returned alongside streamed responses.

### 4. Vector Search and Metadata Filtering
- Semantic similarity search using ChromaDB.
- User-specific and session-specific retrieval filtering.
- Optional document-level filtering.
- Configurable retrieval parameters, including top-K results and similarity threshold.
- Retrieval of relevant document chunks instead of processing entire documents for every query.

### 5. Persistent Conversation Memory
- Conversation history maintained across interactions.
- PostgreSQL-backed chat memory.
- Conversation and message persistence.
- Context continuity for follow-up questions.
- Integration with Spring AI's conversation memory capabilities.

### 6. Secure Authentication
- User registration and login.
- JWT-based authentication.
- Password hashing using BCrypt.
- Protected application endpoints.
- User-specific document and conversation access.

### 7. Real-Time AI Response Streaming
- Server-Sent Events (SSE) for streaming AI responses.
- Incremental token delivery instead of waiting for the complete response.
- Streaming event handling for tokens, sources, completion and errors.
- Frontend integration using Fetch API and ReadableStream.

### 8. API Rate Limiting
- Bucket4j-based rate-limiting integration.
- Request-throttling support to help control API usage.

---

## 🧠 System Architecture

NovaMind AI follows a modular architecture that separates authentication, document processing, vector retrieval, conversational memory and AI response generation.

```text
                   ┌──────────────────────────┐
                   │       Frontend           │
                   │                          │
                   │  Chat Interface          │
                   │  PDF Upload              │
                   │  Conversation History    │
                   └────────────┬─────────────┘
                                │
                          REST APIs
                                │
                   ┌────────────▼─────────────┐
                   │    Spring Boot Backend   │
                   │                          │
                   │  Authentication          │
                   │  Document Processing     │
                   │  Chat Service            │
                   │  RAG Service             │
                   │  Conversation Management │
                   └────────────┬─────────────┘
                                │
                  ┌─────────────┼──────────────┐
                  │             │              │
          ┌───────▼──────┐ ┌────▼─────┐ ┌──────▼──────┐
          │  Document    │ │   RAG    │ │   Memory    │
          │  Processing  │ │ Pipeline │ │ Management  │
          │              │ │          │ │             │
          │ PDF Reader   │ │ Chunking │ │ Chat History│
          │ Text Extract │ │ Embedding│ │ Context     │
          │ Token Split  │ │ Retrieval│ │ Persistence │
          └──────────────┘ └────┬─────┘ └──────┬──────┘
                                │              │
                       ┌────────▼──────┐ ┌─────▼──────┐
                       │   ChromaDB    │ │ PostgreSQL │
                       │               │ │            │
                       │ Vector Store  │ │ Users      │
                       │ Embeddings    │ │ Chats      │
                       │ Metadata      │ │ Messages   │
                       └────────┬──────┘ └────────────┘
                                │
                       ┌────────▼──────┐
                       │  Google Gemini│
                       │               │
                       │ Context-aware │
                       │ AI Responses  │
                       └───────────────┘

              Ollama: nomic-embed-text
              Used for document embeddings
```

---

## 🛠️ Technology Stack

| Layer | Technologies |
|---|---|
| Backend | Java 21, Spring Boot 4.1.0 |
| AI Integration | Spring AI 2.0.0 |
| LLM | Google Gemini 2.0 Flash |
| Embedding Model | Ollama, nomic-embed-text |
| RAG Framework | Spring AI |
| Vector Database | ChromaDB |
| Relational Database | PostgreSQL |
| ORM | Spring Data JPA, Hibernate |
| Authentication | Spring Security, JWT |
| Password Security | BCrypt |
| Real-Time Communication | Server-Sent Events (SSE) |
| Rate Limiting | Bucket4j |
| Frontend | HTML, CSS, JavaScript |
| Build Tool | Maven |

---

## 📂 Project Structure

```text
NovaMind-AI/
│
├── src/
│   └── main/
│       ├── java/
│       │   └── ...
│       │       ├── config/
│       │       ├── controller/
│       │       ├── service/
│       │       ├── repository/
│       │       ├── model/
│       │       ├── security/
│       │       └── ...
│       │
│       └── resources/
│           ├── application.properties
│           ├── static/
│           │   ├── css/
│           │   ├── js/
│           │   └── ...
│           └── ...
│
├── pom.xml
├── mvnw
├── mvnw.cmd
└── README.md
```

---

## ⚙️ Installation and Setup

### Prerequisites

Install the following before running the application:

- Java 21
- Maven (or use the included Maven Wrapper)
- PostgreSQL
- Ollama
- ChromaDB
- Git

### 1. Clone the Repository

```bash
git clone YOUR_GITHUB_REPOSITORY_URL
cd NovaMind-AI
```

### 2. Configure PostgreSQL

Create a PostgreSQL database for the application.

```sql
CREATE DATABASE novamind;
```

Configure the database connection in your application's configuration file.

Update the database URL, username and password according to your local PostgreSQL setup.

### 3. Configure Ollama

Install Ollama and download the embedding model:

```bash
ollama pull nomic-embed-text
```

Make sure the Ollama service is running and accessible to the Spring Boot application.

### 4. Configure ChromaDB

Start a ChromaDB instance and configure its connection in the application properties.

Ensure the vector database is accessible before uploading documents.

### 5. Configure Google Gemini

Generate a Google Gemini API key and configure it using the environment variable expected by the application.

Do not hardcode or commit API keys.

### 6. Run the Spring Boot Application

On Windows:

```powershell
.\mvnw.cmd spring-boot:run
```

Alternatively:

```bash
mvn spring-boot:run
```

The application will start using the configured Spring Boot server port.

---

## 🔄 How the RAG Pipeline Works

The core functionality of NovaMind AI is based on a Retrieval-Augmented Generation architecture.

**Document ingestion**

PDF → Text Extraction → Token Splitting → Embedding Generation → ChromaDB Storage

**Question answering**

User Query → Query Embedding → Similarity Search → Context Retrieval → Gemini → AI Response

The application uses token-based text splitting with a configured chunk size of 512 tokens. Retrieved context is incorporated into the Gemini prompt to generate document-grounded answers.

The retrieval process uses metadata filters to maintain user and session isolation, with support for optional document selection.

---

## ⚡ Real-Time Response Streaming

NovaMind AI uses Server-Sent Events (SSE) to deliver AI responses incrementally.

The backend exposes a streaming response flow using Spring's `SseEmitter` and reactive `Flux<String>` processing.

The application handles the following event types:

| Event | Purpose |
|---|---|
| `sources` | Provides retrieved source document information. |
| `token` | Delivers an incremental response token. |
| `done` | Indicates successful completion. |
| `error` | Communicates a streaming error. |

The frontend consumes streaming responses through the Fetch API and ReadableStream, allowing the application to process POST requests with JSON payloads and authentication headers.

---

## 🔐 Security and Data Management

- JWT-based authentication for protected API access.
- BCrypt password hashing.
- User-specific document retrieval.
- Session-specific conversation context.
- PostgreSQL persistence for application and conversation data.
- ChromaDB metadata filtering for document retrieval isolation.

API keys, database credentials and other sensitive configuration values should be supplied through environment variables rather than committed to the repository.

---

## 🎯 Project Objective

The primary objective of NovaMind AI is to make information stored in documents accessible through intelligent, conversational interactions.

By combining Retrieval-Augmented Generation, vector databases, large language models and persistent conversational memory, the platform demonstrates how document intelligence systems can provide contextual answers based on user-provided information.

---

## ⚠️ Disclaimer

NovaMind AI is an academic and development project intended to demonstrate document intelligence and Retrieval-Augmented Generation concepts.

AI-generated responses may occasionally contain inaccuracies. Users should independently verify important information against the original source documents.

---

## 👨‍💻 Developer

Developed as an AI-powered full-stack application using Java, Spring Boot and modern RAG technologies.

⭐ If you find this project interesting, consider giving the repository a star!
