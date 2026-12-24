#!/usr/bin/env python3
"""
Seed runbooks into pgvector for RAG-based root cause analysis.

Reads markdown files from src/main/resources/runbooks/, chunks them by heading,
embeds them using an OpenAI-compatible embeddings API when a key is configured,
or a deterministic local hashing embedding model otherwise, and stores them in
PostgreSQL with the pgvector extension.

Supported environment variables:
  AUTOSRE_DB_HOST / AUTOSRE_DB_PORT / AUTOSRE_DB_NAME / AUTOSRE_DB_USER / AUTOSRE_DB_PASSWORD
  EMBEDDING_PROVIDER=auto|openai|local
  EMBEDDING_API_KEY, EMBEDDING_MODEL (default text-embedding-3-small),
  EMBEDDING_BASE_URL, EMBEDDING_DIMENSIONS (default 1536)
  OPENAI_API_KEY, ANTHROPIC_API_KEY, GROQ_API_KEY
"""

import json
import os
import re
import sys
import urllib.error
import urllib.request
from typing import Callable, List, Optional

import psycopg2

# Configuration from environment
DB_HOST = os.getenv("AUTOSRE_DB_HOST", "localhost")
DB_PORT = os.getenv("AUTOSRE_DB_PORT", "5432")
DB_NAME = os.getenv("AUTOSRE_DB_NAME", "autosre")
DB_USER = os.getenv("AUTOSRE_DB_USER", "postgres")
DB_PASSWORD = os.getenv("AUTOSRE_DB_PASSWORD", "postgres")

EMBEDDING_PROVIDER = os.getenv("EMBEDDING_PROVIDER", "auto").strip().lower()
EMBEDDING_API_KEY = os.getenv("EMBEDDING_API_KEY", "").strip()
EMBEDDING_MODEL = os.getenv("EMBEDDING_MODEL", "text-embedding-3-small").strip()
EMBEDDING_BASE_URL = os.getenv("EMBEDDING_BASE_URL", "").strip().rstrip("/")
EMBEDDING_DIMENSIONS = int(os.getenv("EMBEDDING_DIMENSIONS", "1536"))

OPENAI_API_KEY = os.getenv("OPENAI_API_KEY", "").strip()
ANTHROPIC_API_KEY = os.getenv("ANTHROPIC_API_KEY", "").strip()
GROQ_API_KEY = os.getenv("GROQ_API_KEY", "").strip()

DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
CHUNK_SIZE = 1000  # Characters per chunk
CHUNK_OVERLAP = 100

TOKEN_PATTERN = re.compile(r"[a-z0-9]+")
FNV_OFFSET_BASIS = 0x811C9DC5
FNV_PRIME = 0x01000193


def has_text(value: Optional[str]) -> bool:
    """Return True when value contains non-whitespace text."""
    return bool(value and value.strip())


def first_non_blank(*values: str) -> str:
    """Return the first non-blank value, or an empty string."""
    for value in values:
        if has_text(value):
            return value.strip()
    return ""


def embed_text_local(text: str, dimensions: int = EMBEDDING_DIMENSIONS) -> List[float]:
    """Generate a deterministic local hashing embedding matching the Java model."""
    vector = [0.0] * dimensions
    if not has_text(text):
        return vector

    for token in TOKEN_PATTERN.findall(text.lower()):
        hash_value = FNV_OFFSET_BASIS
        for byte in token.encode("utf-8"):
            hash_value ^= byte
            hash_value = (hash_value * FNV_PRIME) & 0xFFFFFFFF
        index = hash_value % dimensions
        sign = 1.0 if ((hash_value >> 16) & 1) == 0 else -1.0
        vector[index] += sign

    norm = sum(value * value for value in vector) ** 0.5
    if norm > 0:
        vector = [value / norm for value in vector]
    return vector


def embed_text_openai(text: str) -> List[float]:
    """Call an OpenAI-compatible /embeddings endpoint and return the vector."""
    api_key = first_non_blank(
        EMBEDDING_API_KEY,
        OPENAI_API_KEY,
        ANTHROPIC_API_KEY if EMBEDDING_BASE_URL else "",
        GROQ_API_KEY if EMBEDDING_BASE_URL else "",
    )
    if not api_key and not EMBEDDING_BASE_URL:
        raise RuntimeError(
            "OpenAI-compatible embeddings require OPENAI_API_KEY or EMBEDDING_API_KEY "
            "(or set EMBEDDING_PROVIDER=local)."
        )

    base_url = EMBEDDING_BASE_URL or DEFAULT_OPENAI_BASE_URL
    url = base_url + "/embeddings"
    payload = json.dumps({"model": EMBEDDING_MODEL, "input": text}).encode("utf-8")
    request = urllib.request.Request(
        url,
        data=payload,
        headers={
            "Content-Type": "application/json",
            "Authorization": "Bearer " + (api_key or "local"),
        },
        method="POST",
    )

    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            data = json.loads(response.read().decode("utf-8"))
    except (urllib.error.URLError, urllib.error.HTTPError, ValueError) as exc:
        raise RuntimeError(f"Embedding request failed: {exc}") from exc

    try:
        return [float(value) for value in data["data"][0]["embedding"]]
    except (KeyError, IndexError, TypeError, ValueError) as exc:
        raise RuntimeError("Embedding response did not contain a vector") from exc


def resolve_embedding_function() -> Callable[[str], List[float]]:
    """Select the embedding provider from environment configuration."""
    provider = EMBEDDING_PROVIDER
    if provider in ("local", "hash"):
        print(f"Embeddings: provider=local dimensions={EMBEDDING_DIMENSIONS}")
        return lambda text: embed_text_local(text)
    if provider in ("openai", "openai-compatible"):
        if not first_non_blank(EMBEDDING_API_KEY, OPENAI_API_KEY) and not EMBEDDING_BASE_URL:
            raise RuntimeError(
                "EMBEDDING_PROVIDER=openai requires OPENAI_API_KEY or EMBEDDING_API_KEY "
                "(or set EMBEDDING_PROVIDER=local)."
            )
        print(f"Embeddings: provider=openai model={EMBEDDING_MODEL}")
        return embed_text_openai
    if provider != "auto":
        raise RuntimeError(
            f"Unsupported EMBEDDING_PROVIDER '{EMBEDDING_PROVIDER}'. "
            "Supported values: auto, openai, local"
        )

    if has_text(EMBEDDING_API_KEY) or has_text(OPENAI_API_KEY) or has_text(EMBEDDING_BASE_URL):
        print(f"Embeddings: provider=openai model={EMBEDDING_MODEL}")
        return embed_text_openai
    print(f"Embeddings: provider=local dimensions={EMBEDDING_DIMENSIONS}")
    return lambda text: embed_text_local(text)


def to_vector_literal(vector: List[float]) -> str:
    """Format a Python float list as a pgvector literal."""
    return "[" + ",".join(f"{float(value):.8f}" for value in vector) + "]"


def chunk_markdown(content: str) -> List[str]:
    """Split markdown into chunks by headings."""
    chunks = []
    lines = content.split('\n')
    current_chunk = []

    for line in lines:
        if line.startswith('#'):
            if current_chunk:
                chunk_text = '\n'.join(current_chunk).strip()
                if chunk_text:
                    chunks.append(chunk_text)
                current_chunk = []
        current_chunk.append(line)

    if current_chunk:
        chunk_text = '\n'.join(current_chunk).strip()
        if chunk_text:
            chunks.append(chunk_text)

    return chunks


def get_runbook_files(base_path: str) -> List[str]:
    """Find all markdown runbook files."""
    runbook_files = []
    for root, _, files in os.walk(base_path):
        for file in files:
            if file.endswith('.md'):
                runbook_files.append(os.path.join(root, file))
    return runbook_files


def init_database():
    """Initialize database connection."""
    return psycopg2.connect(
        host=DB_HOST,
        port=int(DB_PORT),
        dbname=DB_NAME,
        user=DB_USER,
        password=DB_PASSWORD
    )


def create_table(conn):
    """Create runbook_chunks table with vector column."""
    cursor = conn.cursor()
    cursor.execute("""
        CREATE TABLE IF NOT EXISTS runbook_chunks (
            id SERIAL PRIMARY KEY,
            runbook_name VARCHAR(255) NOT NULL,
            chunk_index INTEGER NOT NULL,
            content TEXT NOT NULL,
            embedding vector(1536),
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    """)
    cursor.execute("""
        CREATE UNIQUE INDEX IF NOT EXISTS idx_runbook_chunks_unique
        ON runbook_chunks (runbook_name, chunk_index)
    """)
    cursor.execute("""
        CREATE INDEX IF NOT EXISTS idx_runbook_chunks_embedding
        ON runbook_chunks USING ivfflat (embedding vector_cosine_ops)
        WITH (lists = 100)
    """)
    conn.commit()
    cursor.close()


def store_chunk(conn, runbook_name: str, chunk_index: int, content: str, embedding: List[float]):
    """Store or update a runbook chunk with its embedding."""
    cursor = conn.cursor()
    cursor.execute("""
        INSERT INTO runbook_chunks (runbook_name, chunk_index, content, embedding)
        VALUES (%s, %s, %s, %s::vector)
        ON CONFLICT (runbook_name, chunk_index) DO UPDATE
        SET content = EXCLUDED.content,
            embedding = EXCLUDED.embedding
    """, (runbook_name, chunk_index, content, to_vector_literal(embedding)))
    conn.commit()
    cursor.close()


def seed_runbooks(base_path: str):
    """Seed all runbooks into the database."""
    embed = resolve_embedding_function()
    conn = init_database()
    create_table(conn)

    runbook_files = get_runbook_files(base_path)
    print(f"Found {len(runbook_files)} runbook files")

    for file_path in runbook_files:
        runbook_name = os.path.basename(file_path)
        print(f"Processing: {runbook_name}")

        with open(file_path, 'r', encoding='utf-8') as f:
            content = f.read()

        chunks = chunk_markdown(content)
        print(f"  Created {len(chunks)} chunks")

        for i, chunk in enumerate(chunks):
            embedding = embed(chunk)
            store_chunk(conn, runbook_name, i, chunk, embedding)
            print(f"  Stored chunk {i+1}/{len(chunks)}")

    conn.close()
    print("Seeding complete!")


if __name__ == "__main__":
    if len(sys.argv) > 1:
        base_path = sys.argv[1]
    else:
        base_path = "services/ai-agent-service/src/main/resources/runbooks"

    if not os.path.exists(base_path):
        print(f"Error: Path not found: {base_path}")
        sys.exit(1)

    seed_runbooks(base_path)
