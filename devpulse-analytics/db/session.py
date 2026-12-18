from collections.abc import AsyncIterator

from sqlalchemy import text
from sqlalchemy.ext.asyncio import (
    AsyncEngine,
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)

from core.config import Settings, get_settings


def create_engine_from_url(url: str, settings: Settings, *, map_analytics_schema: bool) -> AsyncEngine:
    kwargs: dict = {
        "pool_pre_ping": True,
    }
    if not url.startswith("sqlite"):
        kwargs["pool_size"] = settings.database_pool_size
        kwargs["max_overflow"] = settings.database_max_overflow
    elif map_analytics_schema:
        kwargs["execution_options"] = {"schema_translate_map": {settings.database_schema: None}}
    return create_async_engine(url, **kwargs)


def create_engine_from_settings(settings: Settings) -> AsyncEngine:
    return create_engine_from_url(settings.database_url, settings, map_analytics_schema=True)


class DatabaseManager:
    def __init__(self, settings: Settings | None = None) -> None:
        self._settings = settings or get_settings()
        self.engine: AsyncEngine = create_engine_from_settings(self._settings)
        self.session_factory: async_sessionmaker[AsyncSession] = async_sessionmaker(
            bind=self.engine,
            class_=AsyncSession,
            expire_on_commit=False,
        )

        primary_url = self._settings.resolved_primary_database_url
        if primary_url == self._settings.database_url:
            self.primary_engine: AsyncEngine = self.engine
            self.primary_session_factory: async_sessionmaker[AsyncSession] = self.session_factory
            self._separate_primary_engine = False
        else:
            self.primary_engine = create_engine_from_url(
                primary_url, self._settings, map_analytics_schema=False
            )
            self.primary_session_factory = async_sessionmaker(
                bind=self.primary_engine,
                class_=AsyncSession,
                expire_on_commit=False,
            )
            self._separate_primary_engine = True

    async def check_health(self) -> bool:
        try:
            async with self.engine.connect() as conn:
                await conn.execute(text("SELECT 1"))
            return True
        except Exception:
            return False

    async def check_primary_health(self) -> bool:
        try:
            async with self.primary_engine.connect() as conn:
                await conn.execute(text("SELECT 1"))
            return True
        except Exception:
            return False

    async def dispose(self) -> None:
        await self.engine.dispose()
        if self._separate_primary_engine:
            await self.primary_engine.dispose()


_db_manager: DatabaseManager | None = None


def get_db_manager() -> DatabaseManager:
    global _db_manager
    if _db_manager is None:
        _db_manager = DatabaseManager(get_settings())
    return _db_manager


def set_db_manager(manager: DatabaseManager | None) -> None:
    global _db_manager
    _db_manager = manager


async def get_db_session() -> AsyncIterator[AsyncSession]:
    manager = get_db_manager()
    async with manager.session_factory() as session:
        yield session
