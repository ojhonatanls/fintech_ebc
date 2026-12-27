FROM python:3.12-slim
WORKDIR /app
COPY shard-router/src/ .
ENV PYTHONDONTWRITEBYTECODE=1
ENV PYTHONUNBUFFERED=1
EXPOSE 8090
CMD ["python", "shard_router_app.py"]
