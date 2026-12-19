"""Stateless script endpoints of the Persona Studio (plan 77/1.7), for scripts (the Bruno flow in bruno/) and tests.

The endpoints live with the feature that owns them (features/<id>/api.py) and are registered by that feature's `api` hook, so the
shell needs no list. This module only re-exports the existing ones under their old names; a new feature's endpoints need no edit here.
Each call carries everything it needs: the UI's handlers keep their workbench in session state, which a script cannot rely on.
The server listens on 127.0.0.1 only. Persona ids are checked against the personas folder.
"""
from __future__ import annotations

from features.export.api import api_export
from features.media.api import api_flow_clips, api_prepare, api_process
from features.sources.api import api_import_local

ENDPOINTS = (api_import_local, api_process, api_prepare, api_export, api_flow_clips)
