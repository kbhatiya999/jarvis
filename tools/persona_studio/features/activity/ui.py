"""Activity tab: the whole file ledger and where things live."""
from __future__ import annotations

import gradio as gr

from features.activity.handlers import PLACES_HEADERS, where_things_live
from studio.context import Context
from studio.ui_kit import ledger_panel


def build(ctx: Context) -> None:
    gr.Markdown("Everything the studio creates, updates, moves or deletes is written here with its full path. "
                "The ledger is a plain file you can open: nothing is hidden.")
    ledger_panel(None)
    gr.Markdown("### Where things live")
    places = gr.Dataframe(value=where_things_live, headers=PLACES_HEADERS, interactive=False, wrap=True, max_chars=None)
    refresh = gr.Button("Refresh folder sizes")
    refresh.click(where_things_live, None, places, api_name="ui_activity_places")
