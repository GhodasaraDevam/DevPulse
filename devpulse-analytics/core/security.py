import hmac
from dataclasses import dataclass
from typing import Protocol
from uuid import UUID

import httpx
import jwt
from fastapi import Depends, Header, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from jwt import PyJWTError

from core.config import Settings, get_settings
from core.logging import request_id_var

bearer_scheme = HTTPBearer(auto_error=False)


@dataclass(frozen=True)
class AuthenticatedUser:
    user_id: UUID
    email: str | None = None


class WorkspaceAccessVerifier(Protocol):
    async def verify_workspace_membership(
        self,
        workspace_id: UUID,
        user: AuthenticatedUser,
        raw_token: str,
    ) -> None: ...


class BackendHttpWorkspaceAccessVerifier:
    """Verifies workspace membership against Java backend's workspace endpoint."""

    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    async def verify_workspace_membership(
        self,
        workspace_id: UUID,
        user: AuthenticatedUser,
        raw_token: str,
    ) -> None:
        base_url = self._settings.backend_auth_verify_url.strip().rstrip("/")
        if not base_url:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Workspace authorization verification is not configured",
            )

        url = f"{base_url}/{workspace_id}"
        headers = {"Authorization": f"Bearer {raw_token}"}
        req_id = request_id_var.get()
        if req_id:
            headers["X-Request-Id"] = req_id
        try:
            async with httpx.AsyncClient(
                timeout=self._settings.backend_auth_timeout_seconds
            ) as client:
                response = await client.get(
                    url,
                    headers=headers,
                )
        except httpx.HTTPError as exc:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Unable to verify workspace authorization",
            ) from exc

        if response.status_code == status.HTTP_200_OK:
            return
        if response.status_code == status.HTTP_401_UNAUTHORIZED:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or inactive user credentials",
            )
        if response.status_code in (status.HTTP_403_FORBIDDEN, status.HTTP_404_NOT_FOUND):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Workspace not found",
            )
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Workspace authorization check failed",
        )


def decode_jwt_token(token: str, settings: Settings) -> AuthenticatedUser:
    secret = settings.jwt_secret
    if not secret or len(secret.encode("utf-8")) < 32:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="JWT verification is not configured",
        )
    try:
        payload = jwt.decode(
            token,
            secret,
            algorithms=["HS256"],
            issuer=settings.jwt_issuer,
            options={"require": ["sub", "exp", "iss"]},
        )
        user_id = UUID(str(payload["sub"]))
    except (PyJWTError, ValueError, KeyError) as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or expired access token",
        ) from exc

    email = payload.get("email")
    return AuthenticatedUser(user_id=user_id, email=str(email) if email else None)


def get_workspace_access_verifier(
    settings: Settings = Depends(get_settings),
) -> WorkspaceAccessVerifier:
    return BackendHttpWorkspaceAccessVerifier(settings)


async def require_authenticated_user(
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer_scheme),
    settings: Settings = Depends(get_settings),
) -> tuple[AuthenticatedUser, str]:
    if credentials is None or credentials.scheme.lower() != "bearer" or not credentials.credentials:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing bearer token",
        )
    user = decode_jwt_token(credentials.credentials, settings)
    return user, credentials.credentials


async def require_workspace_member(
    workspace_id: UUID,
    auth: tuple[AuthenticatedUser, str] = Depends(require_authenticated_user),
    verifier: WorkspaceAccessVerifier = Depends(get_workspace_access_verifier),
) -> AuthenticatedUser:
    user, raw_token = auth
    await verifier.verify_workspace_membership(workspace_id, user, raw_token)
    return user


async def require_analytics_admin(
    x_analytics_admin_key: str | None = Header(default=None, alias="X-Analytics-Admin-Key"),
    settings: Settings = Depends(get_settings),
) -> str:
    configured = settings.analytics_admin_api_key.strip()
    if not configured:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Analytics administrative API key is not configured",
        )
    if not x_analytics_admin_key or not hmac.compare_digest(x_analytics_admin_key.strip(), configured):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Analytics administrative privileges required",
        )
    return "analytics-admin"
