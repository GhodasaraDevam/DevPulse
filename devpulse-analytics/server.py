"""Cloud-ready single-process Uvicorn entrypoint honoring the PORT environment variable."""

import os

import uvicorn

DEFAULT_HOST = "0.0.0.0"
DEFAULT_PORT = 8000


def resolve_port(raw_port: str | None = None) -> int:
    value = os.environ.get("PORT") if raw_port is None else raw_port
    if value is None or not value.strip():
        return DEFAULT_PORT
    try:
        port = int(value.strip())
    except ValueError as exc:
        raise ValueError(f"Invalid PORT value: {value!r}; expected an integer between 1 and 65535") from exc
    if not (1 <= port <= 65535):
        raise ValueError(f"Invalid PORT value: {port}; expected an integer between 1 and 65535")
    return port


def main() -> None:
    uvicorn.run(
        "main:app",
        host=DEFAULT_HOST,
        port=resolve_port(),
        workers=1,
    )


if __name__ == "__main__":
    main()
