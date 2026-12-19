"""FastAPI desktop server, baseline seeder, background feed loop, and Situation Brief API."""

from __future__ import annotations

import asyncio
import json
import os
import sys
import threading
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Awaitable, Callable

from fastapi import Body, FastAPI, HTTPException, Query, Request
from fastapi.responses import FileResponse, HTMLResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

from server.feeds import sync_all_feeds
from server.inform import load_inform_dataset
from server.models import FeedStatus, HazardEvent
from server.store import HazardStore
from server.taxonomy import NATURAL_CATEGORIES, NON_NATURAL_CATEGORIES, SURVIVAL_CHECKLISTS

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_DB_PATH = PROJECT_ROOT / "data" / "hazards_cache.sqlite"
DEFAULT_BASELINE_PATH = PROJECT_ROOT / "data" / "baseline_hazards.json"
DEFAULT_WEB_DIR = PROJECT_ROOT / "web"

SyncCallable = Callable[..., Awaitable[tuple[list[HazardEvent], list[FeedStatus]]]]


class BriefRequest(BaseModel):
    """Optional filter and formatting payload for POST /api/brief."""

    domain: str | None = None
    categories: list[str] | str | None = None
    severity: list[str] | str | None = None
    window_hours: int | None = None
    q: str | None = None
    lat: float | None = None
    lon: float | None = None
    radius_km: float | None = None
    event_ids: list[str] | None = None
    title: str = "AegisGlobe Executive Situation Brief"
    max_items: int = Field(default=12, ge=1, le=100)


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _flatten_csv_params(values: list[str] | str | None) -> list[str] | None:
    if not values:
        return None
    raw_list = [values] if isinstance(values, str) else list(values)
    items: list[str] = []
    for entry in raw_list:
        for part in str(entry).split(","):
            cleaned = part.strip().lower()
            if cleaned:
                items.append(cleaned)
    return items or None


def _read_baseline_metadata(baseline_path: Path) -> tuple[str, list[dict[str, Any]]]:
    if not baseline_path.exists():
        return "", []
    try:
        payload = json.loads(baseline_path.read_text(encoding="utf-8"))
        synced_at = str(payload.get("synced_at") or "")
        feeds = list(payload.get("feeds") or [])
        return synced_at, feeds
    except Exception:
        return "", []


_FALLBACK_STORE_LOCK = threading.Lock()


def _ensure_store(target_app: FastAPI) -> HazardStore:
    store: HazardStore | None = getattr(target_app.state, "store", None)
    if store is not None:
        return store

    lock: threading.Lock = getattr(target_app.state, "store_lock", _FALLBACK_STORE_LOCK)
    with lock:
        store = getattr(target_app.state, "store", None)
        if store is not None:
            return store

        db_path: Path = target_app.state.db_path
        baseline_path: Path = target_app.state.baseline_path
        new_store = HazardStore(str(db_path))

        baseline_sync, baseline_feeds = _read_baseline_metadata(baseline_path)
        target_app.state.baseline_feeds = baseline_feeds

        if new_store.get_counts()["total"] == 0 and baseline_path.exists():
            new_store.load_snapshot(baseline_path, mark_cached=True)

        feed_rows = new_store.get_feed_statuses()
        latest_feed_sync = max((str(f.get("last_sync") or "") for f in feed_rows), default="")
        target_app.state.last_sync = latest_feed_sync or baseline_sync or ""
        target_app.state.store = new_store
        return new_store


async def _run_sync(target_app: FastAPI) -> tuple[list[HazardEvent], list[FeedStatus], str]:
    lock: asyncio.Lock = target_app.state.sync_lock
    async with lock:
        store = _ensure_store(target_app)
        custom_sync: SyncCallable | None = target_app.state.sync_fn
        sync_callable = custom_sync if custom_sync is not None else sync_all_feeds
        events, statuses = await sync_callable(store=store)
        synced_at = _utc_now_iso()
        target_app.state.last_sync = synced_at
        return events, statuses, synced_at


async def _background_sync_loop(target_app: FastAPI, interval_seconds: int) -> None:
    while True:
        try:
            await _run_sync(target_app)
        except asyncio.CancelledError:
            raise
        except Exception:
            # Keep serving cached/baseline hazards if an unexpected sync error occurs.
            pass
        await asyncio.sleep(max(1, int(interval_seconds)))


def _should_enable_bg_sync(explicit: bool | None) -> bool:
    if explicit is not None:
        return explicit
    env_flag = (os.environ.get("AEGISGLOBE_DISABLE_BG_SYNC") or "").strip().lower()
    if env_flag in {"1", "true", "yes"}:
        return False
    if "pytest" in sys.modules:
        return False
    return True


def create_app(
    *,
    db_path: str | Path | None = None,
    baseline_path: str | Path | None = None,
    web_dir: str | Path | None = None,
    enable_background_sync: bool | None = None,
    sync_interval_seconds: int = 300,
    sync_fn: SyncCallable | None = None,
) -> FastAPI:
    """Construct the AegisGlobe FastAPI application."""
    resolved_db = Path(db_path or os.environ.get("AEGISGLOBE_DB_PATH") or DEFAULT_DB_PATH)
    resolved_baseline = Path(
        baseline_path or os.environ.get("AEGISGLOBE_BASELINE_PATH") or DEFAULT_BASELINE_PATH
    )
    resolved_web = Path(web_dir or os.environ.get("AEGISGLOBE_WEB_DIR") or DEFAULT_WEB_DIR)
    bg_enabled = _should_enable_bg_sync(enable_background_sync)

    @asynccontextmanager
    async def lifespan(application: FastAPI):
        _ensure_store(application)
        bg_task: asyncio.Task[None] | None = None
        if bg_enabled:
            bg_task = asyncio.create_task(
                _background_sync_loop(application, sync_interval_seconds)
            )
            # Yield briefly so an initial async sync iteration can start promptly.
            await asyncio.sleep(0)
        try:
            yield
        finally:
            if bg_task is not None:
                bg_task.cancel()
                await asyncio.gather(bg_task, return_exceptions=True)
            lock: threading.Lock = getattr(application.state, "store_lock", _FALLBACK_STORE_LOCK)
            with lock:
                store: HazardStore | None = getattr(application.state, "store", None)
                if store is not None:
                    store.close()
                    application.state.store = None

    application = FastAPI(
        title="AegisGlobe Global Disasters Command Center",
        version="1.2.0",
        lifespan=lifespan,
    )
    application.state.db_path = resolved_db
    application.state.baseline_path = resolved_baseline
    application.state.web_dir = resolved_web
    application.state.sync_fn = sync_fn
    application.state.sync_lock = asyncio.Lock()
    application.state.store_lock = threading.Lock()
    application.state.store = None
    application.state.last_sync = ""
    application.state.baseline_feeds = []

    @application.get("/api/health")
    def get_health(request: Request) -> dict[str, Any]:
        store = _ensure_store(request.app)
        counts = store.get_counts()
        return {
            "status": "ok",
            "count": counts["total"],
            "last_sync": request.app.state.last_sync or "",
        }

    @application.get("/api/hazards")
    def get_hazards(
        request: Request,
        domain: str | None = None,
        categories: list[str] | None = Query(default=None),
        severity: list[str] | None = Query(default=None),
        window_hours: int | None = None,
        q: str | None = None,
        lat: float | None = None,
        lon: float | None = None,
        radius_km: float | None = None,
    ) -> dict[str, Any]:
        store = _ensure_store(request.app)
        hazards = store.query_events(
            domain=domain,
            categories=_flatten_csv_params(categories),
            severity=_flatten_csv_params(severity),
            window_hours=window_hours,
            q=q,
            lat=lat,
            lon=lon,
            radius_km=radius_km,
        )
        counts = store.get_counts(hazards)
        return {
            "hazards": hazards,
            "counts": counts,
            "synced_at": request.app.state.last_sync or "",
        }

    @application.post("/api/sync")
    async def post_sync(request: Request) -> dict[str, Any]:
        events, statuses, synced_at = await _run_sync(request.app)
        store = _ensure_store(request.app)
        counts = store.get_counts()
        persisted_feeds = store.get_feed_statuses() or [st.to_dict() for st in statuses]
        return {
            "status": "ok",
            "fetched": len(events),
            "count": counts["total"],
            "counts": counts,
            "synced_at": synced_at,
            "feeds": persisted_feeds,
        }

    @application.get("/api/feeds/status")
    def get_feeds_status(request: Request) -> dict[str, Any]:
        store = _ensure_store(request.app)
        feeds = store.get_feed_statuses()
        if not feeds:
            feeds = list(request.app.state.baseline_feeds)
        return {"feeds": feeds}

    @application.get("/api/checklists")
    def get_checklists() -> dict[str, Any]:
        return {
            "checklists": SURVIVAL_CHECKLISTS,
            "categories": {
                "natural": NATURAL_CATEGORIES,
                "non_natural": NON_NATURAL_CATEGORIES,
            },
        }

    @application.get("/api/inform")
    def get_inform() -> dict[str, Any]:
        return load_inform_dataset()

    @application.post("/api/brief")
    def post_brief(
        request: Request,
        payload: BriefRequest | None = Body(default=None),
    ) -> dict[str, Any]:
        store = _ensure_store(request.app)
        params = payload or BriefRequest()
        events = store.query_events(
            domain=params.domain,
            categories=_flatten_csv_params(params.categories),
            severity=_flatten_csv_params(params.severity),
            window_hours=params.window_hours,
            q=params.q,
            lat=params.lat,
            lon=params.lon,
            radius_km=params.radius_km,
        )
        if params.event_ids:
            wanted = {eid.strip() for eid in params.event_ids if eid.strip()}
            events = [ev for ev in events if ev["id"] in wanted]
        return store.build_situation_brief(
            events,
            title=params.title,
            max_items=params.max_items,
        )

    @application.get("/baseline_hazards.json")
    def get_baseline_hazards(request: Request) -> FileResponse:
        path: Path = request.app.state.baseline_path
        if not path.is_file():
            raise HTTPException(status_code=404, detail="Baseline hazard snapshot not found")
        return FileResponse(path, media_type="application/json")

    if (resolved_web / "index.html").is_file():
        application.mount("/", StaticFiles(directory=str(resolved_web), html=True), name="web")
    else:

        @application.get("/", response_class=HTMLResponse)
        def fallback_root() -> str:
            return (
                "<!doctype html><html><head><title>AegisGlobe Command</title></head>"
                "<body><h1>AegisGlobe Command Server Online</h1>"
                "<p>API active on /api/health, /api/hazards, /api/brief. "
                "Static web UI directory not built yet.</p></body></html>"
            )

    return application


app = create_app()
