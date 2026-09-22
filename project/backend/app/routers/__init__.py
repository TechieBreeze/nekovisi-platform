"""API 路由入口"""

from fastapi import APIRouter

from app.routers.accounts import router as accounts_router
from app.routers.contests import router as contests_router
from app.routers.files import router as files_router
from app.routers.registration import router as registration_router
from app.routers.rooms import router as rooms_router
from app.routers.tools import router as tools_router

api_router = APIRouter()


@api_router.get("/health")
def health_check():
    return {"status": "ok", "version": "0.1.0"}


api_router.include_router(tools_router)
api_router.include_router(registration_router)
api_router.include_router(accounts_router)
api_router.include_router(rooms_router)
api_router.include_router(contests_router)
api_router.include_router(files_router)
