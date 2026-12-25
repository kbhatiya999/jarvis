"""The Audio -> Review page (plans 111/1.47, 146/1.3): owner approval view and redacted beta listener view."""
from __future__ import annotations

import gradio as gr

from features.audio import review_handlers as rh
from studio.profile import is_beta, redact

REVIEW_CSS = """
<style>
.review-btn-row { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.review-btn-row > button { flex: 0 0 auto !important; width: auto !important; min-width: 0 !important; }
</style>
"""

BETA_WELCOME = (
    "You will hear short spoken sentences. For each one say whether you could understand every word. "
    "There are no right answers and nobody is checking you. It takes about 10 minutes. "
    "Only the project owner sees your answers."
)
BETA_NAME_ERROR = "Enter 2 to 20 letters or numbers only (no spaces or symbols)."
BETA_THANK_YOU = "Thank you. You are done. Your answers go to the project owner."


def _first_unrated_index(clips: list[dict], ratings: dict[str, dict]) -> int:
    for idx, clip in enumerate(clips):
        if clip["id"] not in ratings:
            return idx
    return 0


def _clip_view(round_id: str | None, index: int, message: str = ""):
    clips = rh.load_clips(round_id)
    ratings = rh.load_ratings(round_id)
    summary = rh.summary_markdown(round_id, clips, ratings, include_listeners=True)
    status = rh.approval_status_text(round_id)
    if not round_id or not clips:
        heading = "### No clips to review" if not round_id else f"### No clips found for `{round_id}`"
        return (
            0, heading, None, gr.update(open=False), "", "Not rated yet.",
            rh.DEFAULT_CLARITY, "Usable", [], "", summary, status, message,
        )
    idx = max(0, min(index, len(clips) - 1))
    clip = clips[idx]
    earlier = ratings.get(clip["id"])
    heading = f"### Clip {idx + 1} of {len(clips)}"
    audio_path = rh.clip_audio_path(round_id, clip)
    words = clip.get("text") or "(no text recorded)"
    earlier_md = rh.format_earlier_rating(earlier)
    clarity = earlier["clarity"] if earlier else rh.DEFAULT_CLARITY
    verdict = rh.verdict_label(earlier["verdict"]) if earlier else "Usable"
    reasons = list(earlier["reasons"]) if earlier else []
    note = earlier["note"] if earlier else ""
    if audio_path is None and not message:
        message = f"Audio file missing for clip `{clip['id']}`."
    return (
        idx, heading, audio_path, gr.update(open=False), words, earlier_md,
        clarity, verdict, reasons, note, summary, status, message,
    )


def _select_round(round_id: str | None):
    clips = rh.load_clips(round_id)
    ratings = rh.load_ratings(round_id)
    return _clip_view(round_id, _first_unrated_index(clips, ratings) if clips else 0)


def _refresh(current_round: str | None, current_index: int):
    choices = rh.list_review_rounds()
    picked = current_round if current_round in choices else (choices[0] if choices else None)
    idx = current_index if picked == current_round else 0
    if picked != current_round and picked:
        clips = rh.load_clips(picked)
        ratings = rh.load_ratings(picked)
        idx = _first_unrated_index(clips, ratings) if clips else 0
    return (gr.update(choices=choices, value=picked), *_clip_view(picked, idx))


def _save_and_next(
    round_id: str | None, index: int, clarity: float | int,
    verdict: str, reasons: list[str] | None, note: str | None,
):
    clips = rh.load_clips(round_id)
    if not round_id or not clips:
        return _clip_view(round_id, 0, "Select a round with clips first.")
    idx = max(0, min(index, len(clips) - 1))
    clip = clips[idx]
    try:
        rh.save_rating(round_id, clip["id"], clarity, verdict, reasons, note)
    except (OSError, ValueError) as exc:
        return _clip_view(round_id, idx, f"Could not save rating: {exc}")
    if idx + 1 < len(clips):
        return _clip_view(round_id, idx + 1, f"Saved clip `{clip['id']}`.")
    return _clip_view(round_id, idx, f"Saved clip `{clip['id']}`. Last clip reached.")


def _step_clip(round_id: str | None, index: int, delta: int):
    clips = rh.load_clips(round_id)
    if not round_id or not clips:
        return _clip_view(round_id, 0)
    return _clip_view(round_id, max(0, min(index + delta, len(clips) - 1)))


def _approve(round_id: str | None):
    _, msg = rh.approve_round(round_id)
    return rh.summary_markdown(round_id, include_listeners=True), rh.approval_status_text(round_id), msg


def _withdraw(round_id: str | None):
    _, msg = rh.withdraw_approval(round_id)
    return rh.summary_markdown(round_id, include_listeners=True), rh.approval_status_text(round_id), msg


def _beta_done_text(clips: list[dict], ratings: dict[str, dict], skipped_ids: list[str]) -> str:
    if not clips:
        return ""
    covered = set(ratings.keys()) | set(skipped_ids)
    return redact(BETA_THANK_YOU) if all(c["id"] in covered for c in clips) else ""


def _beta_clip_view(rater: str, index: int, skipped_ids: list[str], message: str = ""):
    round_id = rh.default_review_round()
    clips = rh.load_clips(round_id)
    ratings = rh.load_ratings(round_id, rater=rater) if (round_id and rater) else {}
    done_txt = _beta_done_text(clips, ratings, skipped_ids)
    if not round_id or not clips:
        return (
            0, list(skipped_ids), redact("### No clips available right now"), None,
            gr.update(open=False), "", redact("Not rated yet."),
            rh.DEFAULT_CLARITY, "Usable", [], "", redact(message), done_txt,
        )
    idx = max(0, min(index, len(clips) - 1))
    clip = clips[idx]
    earlier = ratings.get(clip["id"])
    heading = redact(f"### Clip {idx + 1} of {len(clips)}")
    audio_path = rh.clip_audio_path(round_id, clip)
    words = redact(clip.get("text") or "(no text recorded)")
    earlier_md = redact(rh.format_earlier_rating(earlier))
    clarity = earlier["clarity"] if earlier else rh.DEFAULT_CLARITY
    verdict = rh.verdict_label(earlier["verdict"]) if earlier else "Usable"
    reasons = list(earlier["reasons"]) if earlier else []
    note = redact(earlier["note"]) if earlier else ""
    if audio_path is None and not message:
        message = "This audio clip is not available right now."
    return (
        idx, list(skipped_ids), heading, audio_path, gr.update(open=False), words,
        earlier_md, clarity, verdict, reasons, note, redact(message), done_txt,
    )


def _beta_error_view(index: int, skipped_ids: list[str], err: Exception):
    msg = redact(f"Something went wrong ({type(err).__name__}). Please try again.")
    return (
        index, list(skipped_ids), gr.update(), gr.update(), gr.update(open=False), gr.update(),
        gr.update(), gr.update(), gr.update(), gr.update(), gr.update(), msg, gr.update(),
    )


def _beta_start(raw_name: str | None):
    try:
        name = rh.normalize_rater(raw_name)
        if not name:
            return (
                "", gr.update(visible=True), gr.update(visible=False), redact(BETA_NAME_ERROR),
                0, [], gr.update(), None, gr.update(open=False), "", "",
                rh.DEFAULT_CLARITY, "Usable", [], "", "", "",
            )
        round_id = rh.default_review_round()
        clips = rh.load_clips(round_id)
        ratings = rh.load_ratings(round_id, rater=name) if round_id else {}
        start_idx = _first_unrated_index(clips, ratings) if clips else 0
        view = _beta_clip_view(name, start_idx, [])
        return (name, gr.update(visible=False), gr.update(visible=True), "", *view)
    except Exception as exc:  # noqa: BLE001
        msg = redact(f"Could not start ({type(exc).__name__}). Please try again.")
        return (
            "", gr.update(visible=True), gr.update(visible=False), msg,
            0, [], gr.update(), None, gr.update(open=False), "", "",
            rh.DEFAULT_CLARITY, "Usable", [], "", "", "",
        )


def _beta_save_and_next(
    rater: str, index: int, skipped_ids: list[str],
    clarity: float | int, verdict: str, reasons: list[str] | None, note: str | None,
):
    try:
        norm = rh.normalize_rater(rater)
        round_id = rh.default_review_round()
        clips = rh.load_clips(round_id)
        if not norm:
            return _beta_clip_view("", index, skipped_ids, BETA_NAME_ERROR)
        if not round_id or not clips:
            return _beta_clip_view(norm, 0, skipped_ids, "No clips are available right now.")
        idx = max(0, min(index, len(clips) - 1))
        clip = clips[idx]
        rh.save_rating(round_id, clip["id"], clarity, verdict, reasons, note, rater=norm)
        next_skipped = [cid for cid in skipped_ids if cid != clip["id"]]
        if idx + 1 < len(clips):
            return _beta_clip_view(norm, idx + 1, next_skipped, f"Saved clip {clip['id']}.")
        return _beta_clip_view(norm, idx, next_skipped, f"Saved clip {clip['id']}. Last clip reached.")
    except Exception as exc:  # noqa: BLE001
        return _beta_error_view(index, skipped_ids, exc)


def _beta_back(rater: str, index: int, skipped_ids: list[str]):
    try:
        norm = rh.normalize_rater(rater)
        if not norm:
            return _beta_clip_view("", index, skipped_ids, BETA_NAME_ERROR)
        return _beta_clip_view(norm, max(0, index - 1), skipped_ids)
    except Exception as exc:  # noqa: BLE001
        return _beta_error_view(index, skipped_ids, exc)


def _beta_skip(rater: str, index: int, skipped_ids: list[str]):
    try:
        norm = rh.normalize_rater(rater)
        round_id = rh.default_review_round()
        clips = rh.load_clips(round_id)
        if not norm:
            return _beta_clip_view("", index, skipped_ids, BETA_NAME_ERROR)
        if not round_id or not clips:
            return _beta_clip_view(norm, 0, skipped_ids, "No clips are available right now.")
        idx = max(0, min(index, len(clips) - 1))
        new_skipped = list(skipped_ids)
        if clips[idx]["id"] not in new_skipped:
            new_skipped.append(clips[idx]["id"])
        next_idx = min(idx + 1, len(clips) - 1)
        return _beta_clip_view(norm, next_idx, new_skipped, f"Skipped clip {clips[idx]['id']}.")
    except Exception as exc:  # noqa: BLE001
        return _beta_error_view(index, skipped_ids, exc)


def _build_beta(ctx) -> None:
    """Beta listener view (plan 146/1.3): no round picker, no summary, no approval, no downloads."""
    gr.HTML(REVIEW_CSS)
    rater_state = gr.State("")
    clip_index = gr.State(0)
    skipped_state = gr.State([])

    with gr.Group(visible=True) as gate_group:
        gr.Markdown(BETA_WELCOME)
        name_box = gr.Textbox(
            label="Your first name or a nickname (letters and numbers, 2 to 20)",
            lines=1,
            max_lines=1,
        )
        with gr.Row(elem_classes=["review-btn-row"]):
            start_btn = gr.Button("Start", variant="primary", size="sm", scale=0)
        gate_msg = gr.Markdown("")

    with gr.Group(visible=False) as review_group:
        clip_heading = gr.Markdown("### Clip 1")
        # Gradio 6.33 replaces show_download_button/show_share_button with buttons=[].
        audio = gr.Audio(
            label="Sample clip",
            type="filepath",
            interactive=False,
            autoplay=False,
            buttons=[],
        )
        with gr.Accordion("Show the words", open=False) as words_acc:
            words_md = gr.Markdown("")
        earlier_md = gr.Markdown("Not rated yet.")
        clarity = gr.Slider(
            0, 10, value=rh.DEFAULT_CLARITY, step=1,
            label="Could you understand every word? 0 = no, 10 = every word",
        )
        verdict = gr.Radio(choices=rh.VERDICT_CHOICES, value="Usable", label="Verdict")
        reasons = gr.CheckboxGroup(choices=rh.REASON_CHOICES, value=[], label="Reasons")
        note = gr.Textbox(label="Note", lines=1, max_lines=1)
        with gr.Row(elem_classes=["review-btn-row"]):
            save_next_btn = gr.Button("Save and next", variant="primary", size="sm", scale=0)
            back_btn = gr.Button("Back", size="sm", scale=0)
            skip_btn = gr.Button("Skip", size="sm", scale=0)
        feedback = gr.Markdown("")
        done_md = gr.Markdown("")

    view_outputs = [
        clip_index, skipped_state, clip_heading, audio, words_acc, words_md,
        earlier_md, clarity, verdict, reasons, note, feedback, done_md,
    ]
    start_btn.click(
        _beta_start, name_box,
        [rater_state, gate_group, review_group, gate_msg, *view_outputs],
        api_name=False, show_progress="hidden",
    )
    save_next_btn.click(
        _beta_save_and_next,
        [rater_state, clip_index, skipped_state, clarity, verdict, reasons, note],
        view_outputs, api_name=False, show_progress="hidden",
    )
    back_btn.click(
        _beta_back, [rater_state, clip_index, skipped_state],
        view_outputs, api_name=False, show_progress="hidden",
    )
    skip_btn.click(
        _beta_skip, [rater_state, clip_index, skipped_state],
        view_outputs, api_name=False, show_progress="hidden",
    )


def _build_owner(ctx) -> None:
    round_choices = rh.list_review_rounds()
    default_round = round_choices[0] if round_choices else None
    init_clips = rh.load_clips(default_round)
    init_ratings = rh.load_ratings(default_round)
    init_idx = _first_unrated_index(init_clips, init_ratings) if init_clips else 0
    init_clip = init_clips[init_idx] if init_clips else None
    init_earlier = init_ratings.get(init_clip["id"]) if init_clip else None

    gr.HTML(REVIEW_CSS)
    clip_index = gr.State(init_idx)

    with gr.Group():
        with gr.Row():
            round_dd = gr.Dropdown(
                choices=round_choices, value=default_round, label="Round",
                allow_custom_value=True, scale=3,
            )
            refresh_btn = gr.Button("Refresh", size="sm", scale=0)

    with gr.Group():
        clip_heading = gr.Markdown(
            f"### Clip {init_idx + 1} of {len(init_clips)}" if init_clips else "### No clips to review"
        )
        audio = gr.Audio(
            value=rh.clip_audio_path(default_round, init_clip),
            label="Sample clip", type="filepath", interactive=False, autoplay=False,
        )
        with gr.Accordion("Show the words", open=False) as words_acc:
            words_md = gr.Markdown(init_clip["text"] if init_clip else "")
        earlier_md = gr.Markdown(rh.format_earlier_rating(init_earlier))
        clarity = gr.Slider(
            0, 10, value=init_earlier["clarity"] if init_earlier else rh.DEFAULT_CLARITY,
            step=1, label="Could you understand every word? 0 = no, 10 = every word",
        )
        verdict = gr.Radio(
            choices=rh.VERDICT_CHOICES,
            value=rh.verdict_label(init_earlier["verdict"]) if init_earlier else "Usable",
            label="Verdict",
        )
        reasons = gr.CheckboxGroup(
            choices=rh.REASON_CHOICES,
            value=list(init_earlier["reasons"]) if init_earlier else [],
            label="Reasons",
        )
        note = gr.Textbox(
            value=init_earlier["note"] if init_earlier else "",
            label="Note", lines=1, max_lines=1,
        )
        with gr.Row(elem_classes=["review-btn-row"]):
            save_next_btn = gr.Button("Save and next", variant="primary", size="sm", scale=0)
            back_btn = gr.Button("Back", size="sm", scale=0)
            skip_btn = gr.Button("Skip", size="sm", scale=0)
        feedback = gr.Markdown("")

    with gr.Group():
        gr.Markdown("### Summary by line type")
        summary_md = gr.Markdown(
            rh.summary_markdown(default_round, init_clips, init_ratings, include_listeners=True)
        )

    with gr.Group():
        gr.Markdown("### Approval")
        approval_status = gr.Markdown(rh.approval_status_text(default_round))
        with gr.Row(elem_classes=["review-btn-row"]):
            approve_btn = gr.Button("Approve for training", variant="primary", size="sm", scale=0)
            withdraw_btn = gr.Button("Withdraw approval", size="sm", scale=0)
        approval_msg = gr.Markdown("")

    view_outputs = [
        clip_index, clip_heading, audio, words_acc, words_md, earlier_md,
        clarity, verdict, reasons, note, summary_md, approval_status, feedback,
    ]
    round_dd.change(_select_round, round_dd, view_outputs, api_name=False, show_progress="hidden")
    refresh_btn.click(_refresh, [round_dd, clip_index], [round_dd, *view_outputs], api_name=False, show_progress="hidden")
    save_next_btn.click(
        _save_and_next, [round_dd, clip_index, clarity, verdict, reasons, note],
        view_outputs, api_name=False, show_progress="hidden",
    )
    back_btn.click(
        lambda rid, idx: _step_clip(rid, idx, -1), [round_dd, clip_index],
        view_outputs, api_name=False, show_progress="hidden",
    )
    skip_btn.click(
        lambda rid, idx: _step_clip(rid, idx, 1), [round_dd, clip_index],
        view_outputs, api_name=False, show_progress="hidden",
    )
    approve_btn.click(_approve, round_dd, [summary_md, approval_status, approval_msg], api_name=False, show_progress="hidden")
    withdraw_btn.click(_withdraw, round_dd, [summary_md, approval_status, approval_msg], api_name=False, show_progress="hidden")
    ctx.demo.load(_refresh, [round_dd, clip_index], [round_dd, *view_outputs], api_name=False, show_progress="hidden")


def build(ctx) -> None:
    if is_beta():
        _build_beta(ctx)
    else:
        _build_owner(ctx)
