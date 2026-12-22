"""The Distill page (plan 101): seven steps, each usable and checkable on its own."""
from __future__ import annotations

import gradio as gr

from core import distill
from features.distill import handlers as h
from features.distill import myvoice as mine
from features.distill.pages.prepare import build_prepare
from core import myvoice
from studio import paths
from studio.layout import Section, sectioned
from studio.ui_kit import ledger_panel, path_box, result_box

NAMES_HEADERS = ["file", "size", "licence", "from", "saved to"]


def delete_block(kind: str, dd: gr.Dropdown) -> None:
    with gr.Accordion("Delete", open=False):
        preview_btn = gr.Button("List what would be deleted")
        preview = path_box("Would delete", lines=4)
        confirm = gr.Checkbox(value=False, label="I confirm: delete these files")
        btn = gr.Button("Delete", variant="stop")
        out = result_box()
    preview_btn.click(lambda n: h.delete_preview(kind, n), dd, [preview, confirm], api_name=False)
    btn.click(lambda n, c: h.delete(kind, n, c), [dd, confirm], [out, dd, confirm], api_name=f"ui_distill_delete_{kind}")
    dd.change(lambda: ("", False), None, [preview, confirm], api_name=False)


def picker(demo_load: list, kind: str, label: str, value: str | None = None) -> gr.Dropdown:
    """A list of the folders of one kind, filled on page load and on Refresh. Nothing is preselected."""
    with gr.Row():
        dd = gr.Dropdown([], value=value, label=label, scale=4, allow_custom_value=True)
        refresh = gr.Button("Refresh", scale=1)
    update = lambda: gr.update(choices=distill.names(h.root(), kind))  # noqa: E731
    refresh.click(update, None, dd, api_name=False)
    demo_load.append((update, dd))
    return dd


def table(files) -> None:
    gr.Dataframe(value=lambda: h.file_rows(files), headers=NAMES_HEADERS, interactive=False, wrap=True, max_chars=None)


def build(ctx) -> None:
    loads: list = []
    gr.Markdown(f"Everything is written under `{h.root()}`. {distill.UNVERIFIED}")

    def engine():
        status = path_box("What exists now", lines=8)
        refresh = gr.Button("Check again")
        refresh.click(h.engine_report, None, status, api_name="ui_distill_status")
        loads.append((h.engine_report, status))
        for name, title in (("rvc", "Conversion environment (RVC v2 inference)"), ("piper", "Training environment (Piper)")):
            with gr.Accordion(title, open=False):
                gr.Markdown("**Packages** (from PyPI and GitHub). " + distill.ENGINE_SIZE_NOTE)
                gr.Dataframe(value=distill.PACKAGE_NOTES[name], headers=["package", "licence", "download", "note"],
                             interactive=False, wrap=True, max_chars=None)
                cmds = path_box("Exact commands, in order", lines=8)
                loads.append((lambda name=name: h.commands_text(name), cmds))
                if name == "rvc":
                    gr.Markdown("**Base model files** (size and hash checked before use):")
                    table(distill.RVC_FILES)
                go = gr.Button("Run the setup", variant="primary")
                out = result_box("Setup output", lines=12)
                go.click(h.setup_engine, gr.State(name), out, api_name=f"ui_distill_setup_{name}")

    def my_voice():
        gr.Markdown("Train a voice conversion model (RVC v2) on your OWN voice. " + myvoice.UNVERIFIED)
        rate = gr.Dropdown(list(myvoice.SAMPLE_RATES), value=40000, label="Sample rate (setup, slicing and training)")
        with gr.Accordion("Training engine setup", open=False):
            state = path_box("What exists now", lines=4)
            check = gr.Button("Check again")
            check.click(mine.engine_line, None, state, api_name="ui_distill_trainer_status")
            loads.append((mine.engine_line, state))
            gr.Markdown("**Source and packages** (from GitHub and PyPI). " + distill.ENGINE_SIZE_NOTE)
            gr.Dataframe(value=myvoice.PACKAGE_NOTES, headers=["package", "licence", "download", "note"],
                         interactive=False, wrap=True, max_chars=None)
            cmds = path_box("Exact commands, in order", lines=8)
            gr.Markdown("**Pretrained files** (size and hash checked before use):")
            files = gr.Dataframe(headers=NAMES_HEADERS, interactive=False, wrap=True, max_chars=None)
            for c, fn in ((cmds, mine.commands_text), (files, mine.file_rows)):
                rate.change(fn, rate, c, api_name=False)
                loads.append((lambda fn=fn: fn(40000), c))
            go = gr.Button("Run the setup", variant="primary")
            setup_out = result_box("Setup output", lines=12)
            go.click(mine.setup_trainer, rate, setup_out, api_name="ui_distill_setup_rvctrain")

        gr.Markdown("**1. Collect the audio.** Your mic takes and/or files or a zip you upload here. About 10 minutes of clean "
                    "speech is suggested. Studio-made clips are refused.")
        name = gr.Textbox(label="Name of this voice (letters, digits, - and _)")
        use = gr.Checkbox(value=True, label=f"Include my mic takes in {paths.VOICE_RECORDINGS}")
        uploads = gr.File(label="Upload my recordings (audio files or a .zip)", file_count="multiple",
                          file_types=[".zip", *myvoice.AUDIO_SUFFIXES], type="filepath")
        collect = gr.Button("Collect the audio", variant="primary")
        collected = result_box(lines=6)
        dd = picker(loads, "myvoice", "My voices")
        info = path_box("Selected voice", lines=4)
        collect.click(mine.collect, [name, use, uploads], [collected, dd], api_name="ui_distill_collect_voice")
        dd.change(mine.voice_info, dd, info, api_name=False)

        gr.Markdown("**2. Prepare.**")
        acc = gr.Dropdown(["mps", "cpu"], value="mps", label="Accelerator (mps is unverified)")
        with gr.Row():
            slice_btn = gr.Button("Slice and resample")
            extract_btn = gr.Button("Extract pitch and features")
        prepared = result_box(lines=10)
        slice_btn.click(mine.preprocess, [dd, rate], prepared, api_name="ui_distill_preprocess")
        extract_btn.click(mine.extract, [dd, rate, acc], prepared, api_name="ui_distill_extract")

        gr.Markdown("**3. Train.** Stopping loses the epochs since the last save.")
        with gr.Row():
            epochs = gr.Number(value=200, precision=0, minimum=1, label="Epochs (total, including resumed)")
            batch = gr.Number(value=4, precision=0, minimum=1, label="Batch size")
            every = gr.Number(value=10, precision=0, minimum=1, label="Save every N epochs")
        inputs = [dd, rate, epochs, batch, every, acc]
        show = gr.Button("Show the exact command")
        cmd = path_box("Training command", lines=8)
        show.click(mine.show_train, inputs, cmd, api_name="ui_distill_show_voice_train")
        with gr.Row():
            start = gr.Button("Start or resume training", variant="primary")
            stop = gr.Button("Stop training", variant="stop")
        out = result_box()
        running = path_box("State", lines=3)
        log = gr.Textbox(label="Log tail (refreshes every 3 seconds)", lines=14, max_lines=14, interactive=False, autoscroll=True)
        start.click(mine.start_training, inputs, out, api_name="ui_distill_start_voice_train")
        stop.click(mine.stop_training, dd, out, api_name="ui_distill_stop_voice_train")
        gr.Timer(3).tick(mine.train_status, dd, [running, log], api_name=False, show_progress="hidden")

        gr.Markdown("**4. Build the index and save the model** (needs the conversion environment from step 1).")
        build_btn = gr.Button("Build index and save the model", variant="primary")
        built = result_box(lines=8)
        build_btn.click(mine.build_model, dd, built, api_name="ui_distill_build_voice_model")
        delete_block("myvoice", dd)

    def model():
        gr.Markdown("No model is preselected. The file is copied, then opened only inside the conversion environment with "
                    "`torch.load(weights_only=True)`; anything else is refused. Set up that environment first. A voice trained on step 2 is already listed here. "
                    "Upload a zip holding one `.pth` (and optionally one `.index`), or give the files separately.")
        name = gr.Textbox(label="Short name for this model (letters, digits, - and _)")
        zip_up = gr.File(label="Upload a .zip with the .pth and .index", file_types=[".zip"], type="filepath")
        with gr.Row():
            with gr.Column():
                pth_up = gr.File(label="Upload the .pth", file_types=[".pth"], type="filepath")
                pth_path = gr.Textbox(label="or its full path")
            with gr.Column():
                idx_up = gr.File(label="Upload the .index (optional)", file_types=[".index"], type="filepath")
                idx_path = gr.Textbox(label="or its full path")
        add = gr.Button("Check and save the model", variant="primary")
        out = result_box()
        dd = picker(loads, "models", "Saved models")
        info = path_box("Record of the selected model", lines=8)
        add.click(h.add_model, [name, pth_up, pth_path, idx_up, idx_path, zip_up], [out, dd], api_name="ui_distill_add_model")
        dd.change(h.model_info, dd, info, api_name=False)
        delete_block("models", dd)

    def settings_row():
        model_dd = picker(loads, "models", "Voice model")
        source = gr.Dropdown(h.source_choices(), value=None, label="Source folder (never modified)")
        with gr.Row():
            pitch = gr.Slider(-24, 24, value=0, step=1, label="Pitch shift (semitones)")
            rate = gr.Slider(0, 1, value=0.5, step=0.05, label="Index rate (needs an .index)")
            f0 = gr.Dropdown(list(distill.F0_METHODS), value="rmvpe", label="f0 method")
        inputs = [model_dd, source, pitch, rate, f0]
        cmd = path_box("Exact command and settings", lines=5)
        for c in inputs:
            c.change(h.show_convert, inputs, cmd, api_name=False)
        return inputs

    def try_ten():
        inputs = settings_row()
        go = gr.Button("Convert 10 clips", variant="primary")
        out = result_box(lines=6)
        players = []
        for _ in range(h.TRY_COUNT):
            with gr.Row():
                players += [gr.Audio(type="filepath", visible=False), gr.Audio(type="filepath", visible=False)]
        go.click(h.try_ten, inputs, [out, *players], api_name="ui_distill_try")
        delete_block("tries", picker(loads, "tries", "Earlier tries"))

    def convert():
        gr.Markdown("Resumable: run again with the same name and settings and only the missing clips are converted.")
        name = gr.Textbox(label="Name of the new dataset")
        inputs = settings_row()
        with gr.Row():
            go = gr.Button("Convert all", variant="primary")
            stop = gr.Button("Stop (keeps what is done)")
        out = result_box(lines=8)
        dd = picker(loads, "converted", "Converted datasets")
        go.click(h.convert_all, [name, *inputs], [out, dd], api_name="ui_distill_convert_all")
        stop.click(h.stop_conversion, None, out, api_name="ui_distill_stop_convert")
        with gr.Accordion("Or make a dataset from typed lines (no recordings needed)", open=False):
            gr.Markdown("A plain voice on this Mac reads each line, then the voice model re-speaks it. One line per clip. The starter lines are original coach sentences. Piper voices are usually tuned on 1000 clips or more, so add more lines for a better voice.")
            tname = gr.Textbox(label="Name of the new dataset")
            tmodel = picker(loads, "models", "Voice model")
            tbase = gr.Dropdown(h.mac_voices(), value=None, label="Plain voice that reads the lines (this Mac's own voices)")
            with gr.Row():
                tpitch = gr.Number(value=0, precision=0, label="Pitch shift (semitones)")
                tindex = gr.Slider(0.0, 1.0, value=0.5, step=0.05, label="Index rate")
                tf0 = gr.Dropdown(list(distill.F0_METHODS), value=distill.F0_METHODS[0], label="Pitch method")
            tlines = gr.Textbox(label="Lines (one per clip)", lines=10, value=h.starter_text())
            tgo = gr.Button("Make the dataset", variant="primary")
            tout = result_box()
            tgo.click(h.dataset_from_text, [tname, tmodel, tbase, tpitch, tindex, tf0, tlines], [tout, dd], api_name="ui_distill_dataset_from_text")
        delete_block("converted", dd)

    def train():
        gr.Markdown("Base checkpoint: needed once.")
        table(distill.PIPER_FILES)
        get = gr.Button("Download the base checkpoint")
        got = result_box()
        get.click(h.download_base, None, got, api_name="ui_distill_download_base")
        dataset = picker(loads, "converted", "Converted dataset")
        check = gr.Button("Check the dataset")
        report = gr.JSON(label="Dataset check")
        check.click(h.check_dataset, dataset, report, api_name="ui_distill_check_dataset")
        name = gr.Textbox(label="Name of this training run (the same name resumes it)")
        with gr.Row():
            epochs = gr.Number(value=200, precision=0, minimum=1, label="Epochs (total, including resumed)")
            batch = gr.Number(value=16, precision=0, minimum=1, label="Batch size")
            acc = gr.Dropdown(["mps", "cpu"], value="mps", label="Accelerator (mps is unverified for Piper)")
        inputs = [dataset, name, epochs, batch, acc]
        show = gr.Button("Show the exact command")
        cmd = path_box("Training command", lines=8)
        show.click(h.show_train, inputs, cmd, api_name="ui_distill_show_train")
        with gr.Row():
            start = gr.Button("Start training", variant="primary")
            stop = gr.Button("Stop training", variant="stop")
        out = result_box()
        state = path_box("State", lines=3)
        log = gr.Textbox(label="Log tail (refreshes every 3 seconds)", lines=14, max_lines=14, interactive=False, autoscroll=True)
        start.click(h.start_training, inputs, out, api_name="ui_distill_start_train")
        stop.click(h.stop_training, name, out, api_name="ui_distill_stop_train")
        gr.Timer(3).tick(h.train_status, name, [state, log], api_name=False, show_progress="hidden")
        delete_block("train", picker(loads, "train", "Training runs"))

    def test():
        gr.Markdown("Export a checkpoint to ONNX, then type a line and listen. The files stay on this Mac; nothing is installed on the phone.")
        run = picker(loads, "train", "Training run")
        ckpt = gr.Dropdown([], value=None, label="Checkpoint (newest first)", allow_custom_value=True)
        run.change(h.checkpoint_choices, run, ckpt, api_name=False)
        go = gr.Button("Export to ONNX")
        out = result_box()
        voices = picker(loads, "export", "Exported voice")
        go.click(h.export, [run, ckpt], [out, voices], api_name="ui_distill_export")
        line = gr.Textbox(label="Line to say", value="Good morning. Let's pick one clear thing to do next.")
        say = gr.Button("Synthesize", variant="primary")
        player = gr.Audio(label="Result (AI voice)", type="filepath")
        said = result_box("Files and command", lines=6)
        say.click(h.synthesize, [voices, line], [player, said], api_name="ui_distill_synthesize")
        delete_block("export", voices)

    def say():
        gr.Markdown("Straight to speech: type a line and hear it in a Piper voice. The voice is one you exported in step 7, or any Piper voice (.onnx and its .json) you bring in below. No training run is needed. The files stay on this Mac.")
        voices = picker(loads, "export", "Voice")
        line = gr.Textbox(label="Line to say", lines=3, value="Good morning. Let's pick one clear thing to do next.")
        with gr.Accordion("Speed, expression and pauses (the defaults are the voice's own)", open=False):
            with gr.Row():
                speed = gr.Slider(0.5, 2.0, value=1.0, step=0.05, label="Speed (1 is normal)")
                pause = gr.Slider(0.0, 2.0, value=0.0, step=0.1, label="Pause between sentences (seconds)")
            with gr.Row():
                use_noise = gr.Checkbox(value=False, label="Set the expression below")
                noise = gr.Slider(0.0, 1.5, value=0.667, step=0.01, label="Variation (noise scale)")
                noise_w = gr.Slider(0.0, 1.5, value=0.8, step=0.01, label="Rhythm variation (noise width)")
        go = gr.Button("Say it", variant="primary")
        player = gr.Audio(label="Result (AI voice)", type="filepath")
        said = result_box("Files and command", lines=6)

        def run(v, t, sp, p, on, n, nw):
            return h.say(v, t, sp, None if not on else n, None if not on else nw, p)
        go.click(run, [voices, line, speed, pause, use_noise, noise, noise_w], [player, said], api_name="ui_distill_say")
        with gr.Accordion("Say it in a voice model (your converted voice)", open=True):
            gr.Markdown("A plain voice on this Mac reads the line, then the voice model re-speaks it, so the result is your line in that voice. The model never leaves this Mac. Needs step 1's conversion engine and base files, and a model added on step 3.")
            vmodel = picker(loads, "models", "Voice model")
            base = gr.Dropdown(h.mac_voices(), value=None, label="Plain voice that reads the line first (this Mac's own voices)")
            with gr.Row():
                vpitch = gr.Number(value=0, precision=0, label="Pitch shift (semitones)")
                vindex = gr.Slider(0.0, 1.0, value=0.5, step=0.05, label="Index rate")
                vf0 = gr.Dropdown(list(distill.F0_METHODS), value=distill.F0_METHODS[0], label="Pitch method")
            vline = gr.Textbox(label="Line to say", lines=3, value="Good morning. Let's pick one clear thing to do next.")
            vgo = gr.Button("Say it in this voice", variant="primary")
            with gr.Row():
                vplain = gr.Audio(label="Plain voice (before)", type="filepath")
                vout = gr.Audio(label="Voice model (AI voice)", type="filepath")
            vsaid = result_box("Files and command", lines=6)
            vgo.click(h.say_in_voice, [vmodel, vline, base, vpitch, vindex, vf0], [vplain, vout, vsaid], api_name="ui_distill_say_in_voice")
        with gr.Accordion("Put this voice in the phone app", open=False):
            gr.Markdown("Writes the files the app's on-device engine reads into `app/src/main/assets/voice-local/martin/` (git-ignored, so the voice is bundled only in your own app build). Run it after exporting, then build and install the app.")
            pgo = gr.Button("Prepare for the app")
            pout = result_box()
            pgo.click(lambda v: h.prepare_phone(v, "Martin James"), voices, pout, api_name="ui_distill_prepare_phone")
        with gr.Accordion("Put the voice converter on the phone (stopgap)", open=False):
            gr.Markdown("Exports the selected voice model and ContentVec embedder to ONNX under `work/distill/phone/rvc/` (git-ignored). ContentVec in fp32 is roughly 360 MB, so push it to the phone's app folder instead of bundling it in the APK.")
            rmodel = picker(loads, "models", "Voice model")
            rgo = gr.Button("Export voice converter for the phone")
            rout = result_box()
            rgo.click(h.prepare_phone_rvc, rmodel, rout, api_name="ui_distill_prepare_phone_rvc")
        with gr.Accordion("Bring in a Piper voice made elsewhere", open=False):
            gr.Markdown("A Piper voice is two files, a .onnx and its .json. They are copied into the studio's export folder; the originals are not changed.")
            name = gr.Textbox(label="Name (letters, digits, - and _)")
            with gr.Row():
                with gr.Column():
                    onnx_up = gr.File(label=".onnx", file_types=[".onnx"], type="filepath")
                    onnx_path = gr.Textbox(label="or its full path")
                with gr.Column():
                    cfg_up = gr.File(label=".json (optional: the .onnx.json next to it is used)", file_types=[".json"], type="filepath")
                    cfg_path = gr.Textbox(label="or its full path")
            add = gr.Button("Bring it in")
            out = result_box()
            add.click(h.import_voice, [name, onnx_up, cfg_up, onnx_path, cfg_path], [out, voices], api_name="ui_distill_import_voice")

    def prepare():
        build_prepare(ctx, loads)
        with gr.Accordion("Developer tools (Bruno uses these)", open=False):
            gr.Markdown("Kept so existing Bruno requests and manual checks keep working. You don't need these for the guided steps above.")
            engine()
            gr.Markdown("---")
            model()

    sectioned([
        Section("distill_prepare", "V1 Prepare", "Prepare", prepare, "Set up the engines, base files, and your voice model."),
        Section("distill_myvoice", "2 Train my voice", "Prepare", my_voice, "Train a conversion model on your own voice."),
        Section("distill_try", "4 Try 10 clips", "Convert", try_ten, "Listen before converting everything."),
        Section("distill_all", "5 Convert all", "Convert", convert, "Write a new dataset in the converted voice."),
        Section("distill_train", "6 Train", "Build", train, "Train the small voice on this Mac."),
        Section("distill_test", "7 Test and export", "Build", test, "Export to ONNX and hear it."),
        Section("distill_say", "8 Say it", "Build", say, "Type a line, hear it in any Piper voice."),
    ], ["Prepare", "Convert", "Build"], nav_width=170)
    ledger_panel("distill")
    for fn, out in loads:
        ctx.demo.load(fn, None, out, api_name=False)
