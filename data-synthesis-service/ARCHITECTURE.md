# Architecture Plan: `data-synthesis-service` (Global Data Liquidity Engine)

This document is the **Implementation Plan** for the brand new microservice being added to the `FinOps Reconciliation Engine` repository. 

Based on rigorous cross-referencing of Global Data Liquidity and the "Information Security Barrier" (which prevents engineers from downloading real banking data due to PII/GDPR), we are architecting a dedicated **Synthetic Data & Extraction Microservice** explicitly designed for a **Local-Only Reality**, avoiding all expensive external SaaS dependencies.

---

## 1. Microservice Overview & Tech Stack
The new service, `data-synthesis-service`, sits alongside `reconciliation-worker` and `audit-service`. Because modern extraction methodologies require libraries natively unavailable in Java, this service is built on a dedicated AI stack entirely isolated to the local network.

*   **Language & Framework:** Python 3.12+ utilizing **FastAPI**.
*   **Message Broker:** **Apache Kafka** supporting **Apache Avro** (via local Confluent Schema Registry).
*   **Deployment:** Docker Compose v2 utilizing `nvidia-container-toolkit` allowing Dockerized GPU passthrough natively on localhost.
*   **Role:** Exists exclusively to acquire, intelligently extract (PDFs/Web) via local LLMs, strictly transcode, and programmatically synthesize financial formats natively into the `finops-minio` container.

---

## 2. Core Operational Modules

### Module A: The Programmatic Synthesis API & Transcoding Middleware
*   **Transcoding Middleware:** 
    *   **The Japanese Zengin Shield:** Zengin XML arrives encoded in **Shift-JIS**. The middleware implements an explicit double-byte transcoding bridge prior to parser injection. When the payload hits the Java `EncodingDetector.java` fallback (`US-ASCII` -> `UTF-8`), the encoding explicitly triggers real-world validation boundaries.
    *   **The EBCDIC / Latin-1 Factor:** Brazilian **CNAB** and legacy European **MT940** formats arrive mapped to EBCDIC or `ISO-8859-1`.
*   **Format Generators & Magic Byte Bounds:** The Service dynamically constructs payloads designed explicitly to trigger the sniffing algorithms programmed in `FormatDetector.java`:
    *   **XLSX Mocking:** Envelopes payloads with the physical ZIP magic byte signature `0x50 0x4B`.
    *   **NACHA:** Synthesizes the strict 94-char fixed-with File Header (`101` priority code).
    *   **SWIFT MT940:** Explicitly truncates PACS.008 Unique End-to-End IDs into unstructured **Tag 86** to specifically test boundary limits evaluated in `MT940FormatParser.java`.

### Module B: The Banking Sandbox Scraper (The "Local Only" Cut)
Because paid SaaS proxies (like Bright Data) are too expensive for enterprise WAF evasion during local dev:
*   **Technology:** `Scrapy` combined natively with `scrapy-selenium` running actively on localhost.
*   **Local Fallback:** If a live bank blocks the developer's IP, the Python scraper simply falls back to parsing raw HTML/PDF samples downloaded manually into a local `data/samples` flat directory.
*   **Template Versioning:** We maintain a **PostgreSQL/JSONB** store in `finops-postgres` tracking template versions. 

### Module C: Vision-Language Model (The "Ollama" Cut)
Replacing expensive LlamaParse APIs and AWS Inf2 hardware clusters exclusively with local open-weights:
*   **Local GPU Passthrough:** The Python service sends extracted PDF text/images directly to the pre-existing **`finops-ollama`** container running at `http://ollama:11434`.
*   **Technology:** Instructs local VLM models like **`qwen2.5`** or **`llava`** to structure the extracted visual tables directly into native JSON on the local GPU, bypassing all cloud latency and billing.
*   **HITL Review Station:** Visual extractions below 65% confidence queue in `GET /api/v1/manual-review/queue` for Human-In-The-Loop override.

### Module D: Local Data Liquidity Router (MinIO & Postgres)
Complete removal of Web3 blockchains (Arweave/Streamr) and Cloud Storage (Backblaze B2/S3):
*   **Storage Backbone:** All synthetic files are saved instantaneously to the local object layer inside the **`finops-minio`** container specifically within the `finops-batches` bucket.
*   **Audit Engine:** Instead of Arweave AO, the Python service calculates cryptographic SHA-256 hashes of the synthesized payloads and writes the integrity logs to a local SQL table inside **`finops-postgres`**.

### Module E: The "Payload" Warehouse (Demographics)
*   **The Hugging Face Ingestor:** Ingests raw datasets from `mitulshah/transaction-categorization` and `SBabu/BankingData` directly into local Python memory for synthesis blending.
*   **Demographic Injection:** Active scraper targeting geo-localized business names to natively fuel Python Faker seeds.

### Module F: The "Ledger Integrity" Constraint (Mathematical Accounting Parity)
*   **The Balancing Engine:** Enforces a Double-Entry Checksum before a file is written: `Opening Balance + Sum(Credits) - Sum(Debits) = Closing Balance`.
*   **The Sub-Total Logic:** Recursive summer ensuring Batch Control records strictly sum-match Entry records.

### Module G: The "Adversarial Chaos" Injector (Dirty Data Testing)
A Python Mutation Factory that deliberately breaks 5% of synthetic data.
*   **The Truncation Trap:** Intentionally severing Payee tags at 35-character limits.
*   **The Date Shift:** Injecting ambiguous geographical dates.
*   **The Duplicate Ghost (SHA-256 Constraint):** Purposely generating structurally identical payloads targeting the `sha256_hash` constraint mapped within `012-create-processed-files.sql`.
*   **The Export CSV Ghost:** Dynamically emitting intentionally nullified header matrices to test robustness against `ExportControllerTest.java` `testCsvHeaderRow` assertion failures.

### Module H: The "Temporal & Calendrical" Logic
*   **The Global Holiday Registry:** Integrates the Python `holidays` library tied to rigorous Currency-to-Country Mapping, moving generated Value Dates to the explicitly defined "Next Business Day" avoiding downstream Java exceptions.
*   **Leap Year Volatility:** Generates transaction spikes targeting February 29th to flush out `LocalDate` parser bugs.

### Module I: The "Job Orchestration" Controller
*   **Redis-Backed State Machine:** Tracks execution status matrices avoiding Temporal Workflow JVM trace race conditions.
*   **Resource Quotas:** Priority Queues prevent massive Golden Tests from completely locking up the `finops-ollama` local GPU tensor cores.

### Module J: The "Forensic Watermarking" Layer
*   **Synthetic Fingerprinting (SynthID concept):** Embeds an invisible `<Proprietary>SYNTHETIC...` XML tag.
*   **The Kill-Switch Metadata:** The Apache Avro payload carries a native `is_synthetic: boolean` toggle evaluated by the local Java Audit pipelines.

### Module K: The "Feedback Loop" (Learning from Rejections)
*   **Automated Retuning (LocaleAware Parser Hook):** If the Java worker encounters invalid Non-Breaking Spaces, it explicitly throws the exception programmed inside `LocaleAwareParser.java` (`"Unable to parse amount..."`). The Python service hooks this stacktrace over Kafka, passing the parameters to `finops-ollama` to correct the Faker string parameters.

---

## 3. Communication Protocol: MinIO S3 & Kafka
Stripping the AWS architecture directly back to the Docker Compose topology:

### The MinIO Presigned URL Pattern
1.  **Synthetic Generation:** Python backend generates the multi-GB payload natively.
2.  **MinIO Upload:** Payloads are uploaded directly to the local S3-compatible daemon at **`http://minio:9000`**.
3.  **Presigned Creation:** Utilizing standard Boto3, a `MinIO Presigned URL` granting HTTP retrieval is issued locally.
4.  **Kafka Eventing:** The service drops the MinIO presigned URL into a Webhook event fired into the local **`finops-kafka:29092`** topic (`synthesis.files.ready`).
5.  **Worker Pull:** The Java `reconciliation-worker` consumes the queue and initiates a dense chunk-based download directly from the adjacent MinIO container layer.

---

## 4. Security: Safe PII Generation (DLP Validation)
The Microsoft Presidio module remains intact exclusively as a **Local Validation Sandbox**, ensuring test data generation algorithms do not inadvertently output authentic SSN/Routing numbers before payloads hit the Java environment (The Birthday Paradox). Data is not broadcast outside the Docker network.

---

## 5. Revised Integration Plan & The Final Stretch
*   **Step 1: Python Scaffolding:** Create `data-synthesis-service` incorporating FastAPI, Boto3 (MinIO overrides), and Scrapy fallback directories.
*   **Step 2: Local Docker Web:** Wire `finops-ollama`, `finops-minio`, and `finops-postgres` directly into the Python container's network matrix.
*   **Step 3: The Chaos Pipeline:** Build the Double-Entry Math Summer and Random Mutation (5% dirty arrays) targeting `FormatDetector.java`.
*   **Step 4: The Validation Loop:** Spin up a local `minio:9000` URL, publish to `kafka:29092`, and observe the Java `reconciliation-worker` physically parse the Presidio-scrubbed Qwen2.5 payload.
