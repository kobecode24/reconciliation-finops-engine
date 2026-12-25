"""Speaks the part of Ollama's API that the worker uses and answers from a list of recorded answers.

The answers in answers.json were given by the real model to exactly these questions. A question that is
not in the list gets "no match", never an invented answer.

With RECORD_FROM=http://ollama:11434 it passes new questions on to the real model and adds the answers.
"""
import json
import os
import threading
import urllib.request
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

FILE = Path(__file__).with_name("answers.json")
RECORD_FROM = os.getenv("RECORD_FROM")
# The worker asks two kinds of questions: which candidate, and whether two names are the same company. This says no to both
UNKNOWN = {"analysis": "This question was not recorded.", "candidate": "NONE", "same": "NO"}

# The answers are stored by the instructions they were given with, as a check sum
recording = json.loads(FILE.read_text()) if FILE.exists() else {"model": None, "answers": {}}
lock = threading.Lock()


def text(request: dict, role: str) -> str:
    return "\n".join(message["content"] for message in request["messages"] if message["role"] == role)


def answer(request: dict) -> str:
    question = text(request, "user")
    instructions = sha256(text(request, "system").encode()).hexdigest()
    if RECORD_FROM:
        return record(request, question, instructions)
    known = recording["answers"].get(instructions, {}).get(question)
    if known is None:
        print(f"Not recorded:\n{question}", flush=True)
        if instructions not in recording["answers"]:
            print("The instructions of the worker have changed since the recording. Record again, see README.md", flush=True)
        return json.dumps(UNKNOWN)
    return known


def record(request: dict, question: str, instructions: str) -> str:
    model = os.environ["RECORD_MODEL"]
    call = urllib.request.Request(f"{RECORD_FROM}/api/chat", json.dumps({**request, "model": model}).encode(),
                                  {"Content-Type": "application/json"})
    with urllib.request.urlopen(call, timeout=300) as response:
        content = json.load(response)["message"]["content"]
    with lock:
        if recording["model"] != model:
            recording.update(model=model, answers={})
        recording["answers"].setdefault(instructions, {})[question] = content
        FILE.write_text(json.dumps(recording, indent=2, ensure_ascii=False, sort_keys=True) + "\n")
    print(f"Recorded:\n{question}{content}", flush=True)
    return content


class Handler(BaseHTTPRequestHandler):
    def do_GET(self) -> None:
        if self.path == "/api/version":
            self.reply({"version": "recorded"})
        else:
            self.send_error(404)

    def do_POST(self) -> None:
        request = json.loads(self.body())
        if self.path != "/api/chat" or request.get("stream"):
            self.send_error(404)
            return
        self.reply({"model": request["model"], "created_at": "2026-01-01T00:00:00Z", "done": True, "done_reason": "stop",
                    "message": {"role": "assistant", "content": answer(request)}})

    def body(self) -> bytes:
        if self.headers.get("Transfer-Encoding") != "chunked":
            return self.rfile.read(int(self.headers["Content-Length"]))
        parts = []  # the worker sends it in chunks, which the standard library does not put together
        while size := int(self.rfile.readline().split(b";")[0], 16):
            parts.append(self.rfile.read(size))
            self.rfile.readline()
        self.rfile.readline()
        return b"".join(parts)

    def reply(self, body: dict) -> None:
        content = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def log_message(self, *_) -> None:
        pass  # the health check would fill the log


ThreadingHTTPServer(("", 11434), Handler).serve_forever()
