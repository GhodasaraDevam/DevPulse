from collections.abc import AsyncIterator

from sqlalchemy import text
from sqlalchemy.ext.asyncio import (
    AsyncEngine,
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)

from core.config import Settings, get_settings


def create_engine_from_settings(settings: Settings) -> AsyncEngine:
    kwargs: dict = {
        "pool_pre_ping": True,
    }
    if not settings.database_url.startswith("sqlite"):
        kwargs["pool_size"] = settings.database_pool_size
        kwargs["max_overflow"] = settings.database_max_overflow
    else:
        kwargs["execution_options"] = {"schema_translate_map": {settings.database_schema: None}}
    return create_async_engine(settings.database_url, **kwargs)


class DatabaseManager:
    def __init__(self, settings: Settings | None = None) -> None:
        self._settings = settings or get_settings()
        self.engine: AsyncEngine = create_engine_from_settings(self._settings)
        self.session_factory: async_sessionmaker[AsyncSession] = async_sessionmaker(
            bind=self.engine,
            class_=AsyncSession,
            expire_on_commit=False,
        )

    async def check_health(self) -> bool:
        try:
            async with self.engine.connect() as conn:
                await conn.execute(text("SELECT 1"))
            return True
        except Exception:
            return False

    async def dispose(self) -> None:
        await self.engine.dispose()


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
