from sqlalchemy import MetaData
from sqlalchemy.orm import DeclarativeBase

ANALYTICS_SCHEMA = "analytics"


class Base(DeclarativeBase):
    metadata = MetaData(schema=ANALYTICS_SCHEMA)
