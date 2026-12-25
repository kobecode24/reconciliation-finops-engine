FROM python:3.13-slim-trixie
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1
WORKDIR /app
COPY requirements.txt .
# Afterwards pip is of no use, and the old libraries inside of it are only a risk
RUN pip install --no-cache-dir -r requirements.txt && pip uninstall -y -q pip
COPY src/ src/
RUN useradd --system --uid 1001 finops
USER 1001
EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
    CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8000/health')"
CMD ["uvicorn", "src.main:app", "--host", "0.0.0.0", "--port", "8000"]
