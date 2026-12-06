from datetime import datetime, timedelta, timezone
from uuid import UUID, uuid4

from fastapi import HTTPException, status
from fastapi.testclient import TestClient

from core.config import Settings
from core.security import AuthenticatedUser, get_workspace_access_verifier
from db.models import IssueProjection, ProjectProjection, SprintProjection
from db.session import DatabaseManager
from main import create_app
from tests.conftest import make_jwt_token


class StubWorkspaceAccessVerifier:
    def __init__(self, allowed_workspaces: set[UUID]) -> None:
        self._allowed = allowed_workspaces

    async def verify_workspace_membership(
        self, workspace_id: UUID, user: AuthenticatedUser, raw_token: str
    ) -> None:
        if workspace_id not in self._allowed:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Workspace not found",
            )


async def _seed_project(
    db_manager: DatabaseManager, ws_id: UUID, proj_id: UUID
) -> None:
    now = datetime.now(timezone.utc)
    async with db_manager.session_factory() as session:
        async with session.begin():
            session.add(
                ProjectProjection(
                    project_id=proj_id,
                    workspace_id=ws_id,
                    name="Core",
                    project_key="CORE",
                    status="ACTIVE",
                    last_event_at=now,
                )
            )
            session.add(
                SprintProjection(
                    sprint_id=uuid4(),
                    workspace_id=ws_id,
                    project_id=proj_id,
                    name="Sprint 1",
                    status="ACTIVE",
                    start_date=now.date() - timedelta(days=2),
                    end_date=now.date() + timedelta(days=5),
                    last_event_at=now,
                )
            )
            session.add(
                IssueProjection(
                    issue_id=uuid4(),
                    workspace_id=ws_id,
                    project_id=proj_id,
                    issue_key="CORE-1",
                    title="Seeded",
                    status="IN_PROGRESS",
                    priority="HIGH",
                    created_at=now - timedelta(hours=60),
                    status_updated_at=now - timedelta(hours=60),
                    last_event_at=now,
                )
            )


async def test_health_endpoint(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    app = create_app(settings=test_settings, db_manager=db_manager)
    with TestClient(app) as client:
        resp = client.get("/health")
    assert resp.status_code == 200
    data = resp.json()
    assert data["status"] == "ok"
    assert data["database"] == "up"


async def test_analytics_endpoints_require_auth_and_enforce_workspace_isolation(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    ws_allowed = uuid4()
    ws_forbidden = uuid4()
    proj_in_allowed = uuid4()
    proj_in_forbidden = uuid4()

    await _seed_project(db_manager, ws_allowed, proj_in_allowed)
    await _seed_project(db_manager, ws_forbidden, proj_in_forbidden)

    app = create_app(settings=test_settings, db_manager=db_manager)
    app.dependency_overrides[get_workspace_access_verifier] = (
        lambda: StubWorkspaceAccessVerifier({ws_allowed})
    )
    from core.config import get_settings

    app.dependency_overrides[get_settings] = lambda: test_settings
    token = make_jwt_token(secret=test_settings.jwt_secret, issuer=test_settings.jwt_issuer)
    headers = {"Authorization": f"Bearer {token}"}

    with TestClient(app) as client:
        # 1. Missing token -> 401
        r_unauth = client.get(
            f"/api/v1/analytics/workspaces/{ws_allowed}/projects/{proj_in_allowed}/velocity"
        )
        assert r_unauth.status_code == 401

        # 2. Cross-workspace access denied -> 404
        r_cross_ws = client.get(
            f"/api/v1/analytics/workspaces/{ws_forbidden}/projects/{proj_in_forbidden}/velocity",
            headers=headers,
        )
        assert r_cross_ws.status_code == 404

        # 3. Project from another workspace probed under allowed workspace -> 404
        r_cross_proj = client.get(
            f"/api/v1/analytics/workspaces/{ws_allowed}/projects/{proj_in_forbidden}/velocity",
            headers=headers,
        )
        assert r_cross_proj.status_code == 404

        # 4. Authorized requests succeed for all 6 endpoints
        for endpoint in (
            "velocity",
            "burndown",
            "throughput",
            "cycle-time",
            "workload",
            "bottlenecks",
        ):
            r_ok = client.get(
                f"/api/v1/analytics/workspaces/{ws_allowed}/projects/{proj_in_allowed}/{endpoint}",
                headers=headers,
            )
            assert r_ok.status_code == 200, f"{endpoint} failed: {r_ok.text}"

        # 5. Invalid date range -> 422
        r_bad_dates = client.get(
            f"/api/v1/analytics/workspaces/{ws_allowed}/projects/{proj_in_allowed}/throughput",
            params={"start_date": "2026-12-10", "end_date": "2026-12-01"},
            headers=headers,
        )
        assert r_bad_dates.status_code == 422


async def test_jwt_negative_cases_are_rejected_without_reaching_workspace_auth(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    import base64
    import json
    import jwt

    class CountingWorkspaceVerifier:
        def __init__(self) -> None:
            self.calls = 0

        async def verify_workspace_membership(
            self, workspace_id: UUID, user: AuthenticatedUser, raw_token: str
        ) -> None:
            self.calls += 1

    ws_id = uuid4()
    proj_id = uuid4()
    await _seed_project(db_manager, ws_id, proj_id)

    verifier = CountingWorkspaceVerifier()
    app = create_app(settings=test_settings, db_manager=db_manager)
    app.dependency_overrides[get_workspace_access_verifier] = lambda: verifier
    from core.config import get_settings

    app.dependency_overrides[get_settings] = lambda: test_settings

    now = datetime.now(timezone.utc)
    valid_claims = {
        "sub": str(uuid4()),
        "iss": test_settings.jwt_issuer,
        "iat": now,
        "exp": now + timedelta(minutes=10),
    }

    # 1. alg=none
    header_none = base64.urlsafe_b64encode(
        json.dumps({"alg": "none", "typ": "JWT"}).encode()
    ).rstrip(b"=").decode()
    body_none = base64.urlsafe_b64encode(
        json.dumps(
            {
                "sub": str(uuid4()),
                "iss": test_settings.jwt_issuer,
                "exp": int((now + timedelta(minutes=10)).timestamp()),
            }
        ).encode()
    ).rstrip(b"=").decode()
    alg_none_token = f"{header_none}.{body_none}."

    # 2. Unsupported algorithm HS512
    hs512_token = jwt.encode(valid_claims, test_settings.jwt_secret, algorithm="HS512")

    # 3. Incorrect issuer
    wrong_iss_token = jwt.encode(
        {**valid_claims, "iss": "evil-issuer"},
        test_settings.jwt_secret,
        algorithm="HS256",
    )

    # 4. Invalid signature
    bad_sig_token = jwt.encode(
        valid_claims,
        "wrong-secret-key-at-least-32-bytes-long-for-test",
        algorithm="HS256",
    )

    # 5. Expired token
    expired_token = make_jwt_token(
        secret=test_settings.jwt_secret,
        issuer=test_settings.jwt_issuer,
        expires_delta=timedelta(minutes=-5),
    )

    # 6. Missing sub claim
    missing_sub_token = jwt.encode(
        {"iss": test_settings.jwt_issuer, "exp": now + timedelta(minutes=10)},
        test_settings.jwt_secret,
        algorithm="HS256",
    )

    # 7. Invalid non-UUID sub claim
    invalid_sub_token = jwt.encode(
        {**valid_claims, "sub": "not-a-uuid"},
        test_settings.jwt_secret,
        algorithm="HS256",
    )

    url = f"/api/v1/analytics/workspaces/{ws_id}/projects/{proj_id}/velocity"
    with TestClient(app) as client:
        for label, bad_token in (
            ("alg=none", alg_none_token),
            ("HS512", hs512_token),
            ("wrong_issuer", wrong_iss_token),
            ("bad_signature", bad_sig_token),
            ("expired", expired_token),
            ("missing_sub", missing_sub_token),
            ("invalid_sub", invalid_sub_token),
        ):
            resp = client.get(url, headers={"Authorization": f"Bearer {bad_token}"})
            assert resp.status_code == 401, f"Expected 401 for {label}, got {resp.status_code}"

    assert verifier.calls == 0
