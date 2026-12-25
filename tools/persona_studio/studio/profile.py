"""Studio profile switch (plan 146/1.2).

STUDIO_PROFILE=beta runs the restricted beta profile (only features marked beta="show" are built);
anything else runs the default owner profile.
"""
from __future__ import annotations

import os


def profile() -> str:
    return "beta" if os.environ.get("STUDIO_PROFILE") == "beta" else "owner"


def is_beta() -> bool:
    return profile() == "beta"
