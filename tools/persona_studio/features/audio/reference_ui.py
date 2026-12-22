"""The Audio -> Reference page (plan 111/1.27): one reference file per step and measured comparisons."""
from __future__ import annotations

import gradio as gr

from features.audio import reference_handlers as rh

COMP_HEADERS = ["Measure", "Reference (measured)", "Your output (measured)", "Difference"]
REF_HEADERS = ["Measure", "Value"]


def build(ctx) -> None:
    files = rh.load_reference_files()

    gr.Markdown(f"_{rh.HONESTY_LINE}_")

    with gr.Row():
        build_btn = gr.Button("Build the reference files", variant="primary")
        refresh_btn = gr.Button("Refresh")
    build_status = gr.Markdown(rh.build_status_text())

    # Step 2: Plain voice
    b2 = rh.BASIS["step2"]
    with gr.Group():
        gr.Markdown(f"### {b2['title']}\n**What this step decides:** {b2['decides']}\n\n**Basis for the decision:** {b2['basis']}")
        s2_words = gr.Textbox(
            label="Reference words (exact transcript)",
            value=files["step2_words"] or rh.MISSING_BUILD,
            interactive=False,
            lines=4,
            max_lines=8,
        )
        s2_btn = gr.Button("Measure my latest output", size="sm")
        s2_table = gr.Dataframe(headers=COMP_HEADERS, interactive=False)
        s2_suggest = gr.Markdown("")

    # Step 3: Expressive voice
    b3 = rh.BASIS["step3"]
    with gr.Group():
        gr.Markdown(f"### {b3['title']}\n**What this step decides:** {b3['decides']}\n\n**Basis for the decision:** {b3['basis']}")
        s3_audio = gr.Audio(
            value=files["step3_wav"],
            label="Delivery reference (melody & rhythm hum, no voice)",
            type="filepath",
            interactive=False,
        )
        s3_ref_table = gr.Dataframe(
            value=rh.reference_rows_step3(files["step3_json"]),
            headers=REF_HEADERS,
            interactive=False,
        )
        s3_btn = gr.Button("Measure my latest output", size="sm")
        s3_table = gr.Dataframe(headers=COMP_HEADERS, interactive=False)
        s3_suggest = gr.Markdown("")

    # Step 4: Voice model
    b4 = rh.BASIS["step4"]
    with gr.Group():
        gr.Markdown(f"### {b4['title']}\n**What this step decides:** {b4['decides']}\n\n**Basis for the decision:** {b4['basis']}")
        s4_audio = gr.Audio(
            value=files["step4_wav"],
            label="Timbre reference (spectrum-shaped noise, no words or melody)",
            type="filepath",
            interactive=False,
        )
        s4_ref_table = gr.Dataframe(
            value=rh.reference_rows_step4(files["step4_json"]),
            headers=REF_HEADERS,
            interactive=False,
        )
        s4_btn = gr.Button("Measure my latest output", size="sm")
        s4_table = gr.Dataframe(headers=COMP_HEADERS, interactive=False)
        s4_suggest = gr.Markdown("")

    # Step 5: Small voice
    b5 = rh.BASIS["step5"]
    with gr.Group():
        gr.Markdown(f"### {b5['title']}\n**What this step decides:** {b5['decides']}\n\n**Basis for the decision:** {b5['basis']}")
        s5_audio = gr.Audio(
            value=files["step5_wav"],
            label="Pace reference (pauses over 400 ms shortened to 400 ms)",
            type="filepath",
            interactive=False,
        )
        s5_ref_table = gr.Dataframe(
            value=rh.reference_rows_step5(files["step5_json"]),
            headers=REF_HEADERS,
            interactive=False,
        )
        s5_btn = gr.Button("Measure my latest output", size="sm")
        s5_table = gr.Dataframe(headers=COMP_HEADERS, interactive=False)
        s5_suggest = gr.Markdown("")

    all_ref_outputs = [
        build_status,
        s2_words,
        s3_audio,
        s3_ref_table,
        s4_audio,
        s4_ref_table,
        s5_audio,
        s5_ref_table,
    ]

    build_btn.click(rh.start_build, None, build_status, api_name="ui_audio_reference_build")
    refresh_btn.click(rh.refresh_all, None, all_ref_outputs, api_name=False, show_progress="hidden")

    s2_btn.click(lambda: rh.measure_step("step2"), None, [s2_table, s2_suggest], api_name=False)
    s3_btn.click(lambda: rh.measure_step("step3"), None, [s3_table, s3_suggest], api_name=False)
    s4_btn.click(lambda: rh.measure_step("step4"), None, [s4_table, s4_suggest], api_name=False)
    s5_btn.click(lambda: rh.measure_step("step5"), None, [s5_table, s5_suggest], api_name=False)

    gr.Timer(3).tick(rh.poll_build, None, all_ref_outputs, api_name=False, show_progress="hidden")
    ctx.demo.load(rh.refresh_all, None, all_ref_outputs, api_name=False, show_progress="hidden")
