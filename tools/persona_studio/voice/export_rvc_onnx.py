"""Runs INSIDE work/distill/rvc-venv (plan 111/1.7), never in the studio's environment.

  export <model.pth> <engine_dir> <out_dir>
      export the RVC v2 (768-dim, f0) synthesizer and ContentVec embedder to ONNX (opset 17, cpu, fp32)
      and write rvc.json into out_dir, then run an onnxruntime shape self-check if onnxruntime is installed.

torch.load is forced to weights_only=True for the whole process, and every download path is blocked.
Prints only pass/fail lines, shapes, and byte sizes; never prints weights or paths into the model folder."""
import json
import math
import os
import sys
from pathlib import Path

# Set before importing torch/faiss/numpy: torch and faiss each ship an OpenMP runtime, and macOS cpu runs segfault without these.
os.environ.update(
    HF_HUB_OFFLINE="1",
    TRANSFORMERS_OFFLINE="1",
    PYTORCH_ENABLE_MPS_FALLBACK="1",
    KMP_DUPLICATE_LIB_OK="TRUE",
    OMP_NUM_THREADS="1",
)


def force_safe_torch():
    import torch

    original = torch.load

    def load(*args, **kwargs):
        kwargs["weights_only"] = True
        return original(*args, **kwargs)

    torch.load = load
    return torch


def block_downloads():
    try:
        import wget
    except ImportError:
        return

    def refuse(url, *args, **kwargs):
        raise RuntimeError(f"Refusing to download {url}: run the setup on step 1.")

    wget.download = refuse


def _match_weight_norm_keys(state_dict, model):
    """Map legacy weight_g/weight_v keys to parametrizations.weight.original0/1 when the model uses parametrized weight_norm."""
    model_keys = set(model.state_dict().keys())
    if not any(k.endswith(".weight_g") for k in state_dict):
        return state_dict
    if not any(".parametrizations.weight.original0" in k for k in model_keys):
        return state_dict
    mapped = {}
    for k, v in state_dict.items():
        if k.endswith(".weight_g"):
            nk = k[: -len(".weight_g")] + ".parametrizations.weight.original0"
            mapped[nk if nk in model_keys else k] = v
        elif k.endswith(".weight_v"):
            nk = k[: -len(".weight_v")] + ".parametrizations.weight.original1"
            mapped[nk if nk in model_keys else k] = v
        else:
            mapped[k] = v
    return mapped


def _strip_weight_norm(module, torch):
    """Remove both parametrized weight_norm and legacy WeightNorm forward pre-hooks across all submodules."""
    for m in module.modules():
        if hasattr(m, "parametrizations") and "weight" in m.parametrizations:
            torch.nn.utils.parametrize.remove_parametrizations(m, "weight", leave_parametrized=True)
        else:
            for hook in list(getattr(m, "_forward_pre_hooks", {}).values()):
                if getattr(hook, "__class__", None).__name__ == "WeightNorm":
                    torch.nn.utils.remove_weight_norm(m)
                    break


def _fmod1(x, torch):
    return x - torch.sign(x) * torch.floor(torch.abs(x))


def _make_export_sine_generator(orig, upsampling_factor: int, torch):
    """Equivalent export-friendly replacement for fast_rvc's SineGenerator.

    Replaces dynamic arange, torch.fmod, in-place ops, torch.rand+slice-write, F.pad on T-1, and nearest interpolate
    with standard ONNX opset 17 ops (buffers, floor/sign/abs, cat, repeat/reshape)."""

    class ExportSineGenerator(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.sampling_rate = float(orig.sampling_rate)
            self.num_harmonics = int(orig.num_harmonics)
            self.sine_amplitude = float(orig.sine_amplitude)
            self.noise_stddev = float(orig.noise_stddev)
            self.voiced_threshold = float(orig.voiced_threshold)
            self.waveform_dim = int(orig.waveform_dim)
            self.upsampling_factor = int(upsampling_factor)
            self.register_buffer(
                "upsampling_grid",
                torch.arange(1, self.upsampling_factor + 1, dtype=torch.float32).reshape(1, 1, -1),
                persistent=False,
            )
            self.register_buffer(
                "harmonic_scale",
                torch.arange(1, self.waveform_dim + 1, dtype=torch.float32).reshape(1, 1, -1),
                persistent=False,
            )
            mask = torch.ones(1, 1, self.waveform_dim, dtype=torch.float32)
            mask[..., 0] = 0.0
            self.register_buffer("non_fund_mask", mask, persistent=False)

        def forward(self, f0: torch.Tensor, upsampling_factor: int = 0):
            with torch.no_grad():
                f0 = f0.unsqueeze(-1)  # [B, T, 1]
                batch_size = f0.shape[0]
                phase_increments = (f0 / self.sampling_rate) * self.upsampling_grid
                # f0 >= 0 so phase_increments + 0.5 >= 0.5; x - floor(x) equals fmod(x, 1.0)
                end_inc = phase_increments[:, :-1, -1:] + 0.5
                phase_remainder = (end_inc - torch.floor(end_inc)) - 0.5
                cumulative_phase = _fmod1(torch.cumsum(phase_remainder, dim=1), torch).to(f0.dtype)
                pad_zero = torch.zeros_like(phase_increments[:, :1, -1:])
                phase_increments = phase_increments + torch.cat([pad_zero, cumulative_phase], dim=1)
                phase_increments = phase_increments.reshape(batch_size, -1, 1) * self.harmonic_scale
                if self.waveform_dim > 1:
                    phase_increments = phase_increments + (
                        torch.rand(1, 1, self.waveform_dim, dtype=f0.dtype, device=f0.device) * self.non_fund_mask
                    )
                sine_waves = torch.sin(2.0 * math.pi * phase_increments) * self.sine_amplitude
                voiced_mask = (f0 > self.voiced_threshold).to(f0.dtype)
                voiced_mask = voiced_mask.repeat(1, 1, self.upsampling_factor).reshape(batch_size, -1, 1)
                noise_amplitude = voiced_mask * self.noise_stddev + (1.0 - voiced_mask) * (self.sine_amplitude / 3.0)
                noise = noise_amplitude * torch.randn_like(sine_waves)
                sine_waveforms = sine_waves * voiced_mask + noise
            return sine_waveforms, voiced_mask, noise

    return ExportSineGenerator()


def _patch_attention_for_export(net_g, torch):
    """Replace dynamic-T helpers in MultiHeadAttention with branch-free, F.pad-free tensor ops for ONNX opset 17."""
    import types

    def _export_get_relative_embeddings(self, embeddings, length):
        ws = self.window_size
        pos = torch.arange(2 * length - 1, device=embeddings.device, dtype=torch.long)
        rel = pos - (length - 1) + ws
        valid = (rel >= 0) & (rel <= 2 * ws)
        safe_idx = torch.clamp(rel, 0, 2 * ws)
        out = embeddings.index_select(1, safe_idx)
        return out * valid.to(embeddings.dtype).view(1, -1, 1)

    def _export_rel_to_abs(self, x):
        # Replaces F.pad(..., [0, length - 1]) with zeros_like + cat.
        # x: [B, H, T, 2*T - 1]
        batch = x.shape[0]
        length = x.shape[2]
        x_padded = torch.cat([x, torch.zeros_like(x[:, :, :, :1])], dim=-1)  # [B, H, T, 2*T]
        x_flat = x_padded.reshape(batch, self.n_heads, -1)  # [B, H, 2*T*T]
        pad_tail = torch.zeros_like(x_padded[:, :, 1:, 0])  # [B, H, T - 1]
        x_flat = torch.cat([x_flat, pad_tail], dim=-1)  # [B, H, (T + 1)*(2*T - 1)]
        return x_flat.reshape(batch, self.n_heads, length + 1, 2 * length - 1)[:, :, :length, length - 1 :]

    def _export_abs_to_rel(self, x):
        # Replaces F.pad(..., [0, length - 1]) and F.pad(..., [length, 0]) with zeros_like + cat.
        # x: [B, H, T, T]
        batch = x.shape[0]
        length = x.shape[2]
        x_padded = torch.cat([x, torch.zeros_like(x[:, :, :, 1:])], dim=-1)  # [B, H, T, 2*T - 1]
        x_flat = x_padded.reshape(batch, self.n_heads, -1)  # [B, H, T*(2*T - 1)]
        pad_head = torch.zeros_like(x[:, :, :, 0])  # [B, H, T]
        x_flat = torch.cat([pad_head, x_flat], dim=-1)  # [B, H, 2*T*T]
        return x_flat.reshape(batch, self.n_heads, length, 2 * length)[:, :, :, 1:]

    for layer in net_g.enc_p.encoder.attn_layers:
        if getattr(layer, "window_size", None):
            layer._get_relative_embeddings = types.MethodType(_export_get_relative_embeddings, layer)
            layer._relative_position_to_absolute_position = types.MethodType(_export_rel_to_abs, layer)
            layer._absolute_position_to_relative_position = types.MethodType(_export_abs_to_rel, layer)


def _export_layer_norm_forward(self, x):
    """Replace fast_rvc's LayerNorm.forward: uses plain Python int from self.gamma.shape instead of traced x.size(-1)."""
    import torch

    channels = int(self.gamma.shape[0])
    x = x.transpose(1, -1)
    x = torch.nn.functional.layer_norm(x, (channels,), self.gamma, self.beta, self.eps)
    return x.transpose(1, -1)


def _export_fused_add_tanh_sigmoid_multiply(input_a, input_b, n_channels):
    import torch

    in_act = input_a + input_b
    t_act, s_act = torch.chunk(in_act, 2, dim=1)
    return torch.tanh(t_act) * torch.sigmoid(s_act)


def _onnx_export(model, args, path: Path, **kwargs):
    import torch

    try:
        torch.onnx.export(model, args, str(path), opset_version=17, do_constant_folding=True, dynamo=False, **kwargs)
    except TypeError:
        torch.onnx.export(model, args, str(path), opset_version=17, do_constant_folding=True, **kwargs)


def _export_generator(model_path: str, out_dir: Path, torch):
    from fast_rvc.algorithm import modules as rvc_modules
    from fast_rvc.algorithm import normalization as rvc_norm
    from fast_rvc.algorithm.synthesizers import Synthesizer

    cpt = torch.load(model_path, map_location="cpu")
    if "config" not in cpt or "emb_g.weight" not in cpt.get("weight", {}):
        raise ValueError("not an RVC voice model (missing config or weights)")
    version = cpt.get("version", "v1")
    if version != "v2":
        raise ValueError(f"expected RVC v2, got {version}")
    use_f0 = int(cpt.get("f0", 1))
    if not use_f0:
        raise ValueError("expected an f0 voice model (f0=true)")
    tgt_sr = int(cpt["config"][-1])
    spk_count = int(cpt["weight"]["emb_g.weight"].shape[0])
    vocoder = cpt.get("vocoder", "HiFi-GAN")

    cfg = list(cpt["config"])
    cfg[-3] = spk_count
    net_g = Synthesizer(*cfg, use_f0=use_f0, text_enc_hidden_dim=768, vocoder=vocoder)
    del net_g.enc_q
    weights = _match_weight_norm_keys(cpt["weight"], net_g)
    net_g.load_state_dict(weights, strict=False)
    net_g = net_g.to("cpu").float().eval()
    for p in net_g.parameters():
        p.requires_grad_(False)
    _strip_weight_norm(net_g, torch)

    inter_channels = int(net_g.enc_p.out_channels)
    if inter_channels != 192:
        raise ValueError(f"expected inter_channels=192, got {inter_channels}")

    if hasattr(net_g.dec, "m_source") and hasattr(net_g.dec.m_source, "l_sin_gen"):
        upp = int(net_g.dec.upp)
        net_g.dec.m_source.l_sin_gen = _make_export_sine_generator(net_g.dec.m_source.l_sin_gen, upp, torch)
        print("PATCH SineGenerator: replaced with export-friendly equivalent", flush=True)

    _patch_attention_for_export(net_g, torch)

    orig_fused = rvc_modules.fused_add_tanh_sigmoid_multiply
    rvc_modules.fused_add_tanh_sigmoid_multiply = _export_fused_add_tanh_sigmoid_multiply
    orig_ln_forward = rvc_norm.LayerNorm.forward
    rvc_norm.LayerNorm.forward = _export_layer_norm_forward

    class RvcGeneratorWrapper(torch.nn.Module):
        def __init__(self, syn):
            super().__init__()
            self.net_g = syn

        def forward(self, phone, phone_lengths, pitch, pitchf, ds, rnd):
            g = self.net_g.emb_g(ds).unsqueeze(-1)
            m_p, logs_p, x_mask = self.net_g.enc_p(phone, pitch, phone_lengths)
            z_p = (m_p + torch.exp(logs_p) * rnd * 0.66666) * x_mask
            z = self.net_g.flow(z_p, x_mask, g=g, reverse=True)
            o = self.net_g.dec(z * x_mask, pitchf, g=g)
            return o

    wrapper = RvcGeneratorWrapper(net_g).eval()
    t_dummy = 64
    dummy = (
        torch.zeros(1, t_dummy, 768, dtype=torch.float32),
        torch.tensor([t_dummy], dtype=torch.int64),
        torch.full((1, t_dummy), 100, dtype=torch.int64),
        torch.full((1, t_dummy), 220.0, dtype=torch.float32),
        torch.zeros(1, dtype=torch.int64),
        torch.zeros(1, inter_channels, t_dummy, dtype=torch.float32),
    )

    part = out_dir / "generator.part.onnx"
    dest = out_dir / "generator.onnx"
    try:
        with torch.no_grad():
            _onnx_export(
                wrapper,
                dummy,
                part,
                input_names=["phone", "phone_lengths", "pitch", "pitchf", "ds", "rnd"],
                output_names=["audio"],
                dynamic_axes={
                    "phone": {1: "T"},
                    "pitch": {1: "T"},
                    "pitchf": {1: "T"},
                    "rnd": {2: "T"},
                    "audio": {2: "N"},
                },
            )
    finally:
        rvc_modules.fused_add_tanh_sigmoid_multiply = orig_fused
        rvc_norm.LayerNorm.forward = orig_ln_forward
    os.replace(part, dest)
    print(f"EXPORT generator.onnx: PASS ({dest.stat().st_size} bytes)", flush=True)

    meta = {
        "sample_rate": tgt_sr,
        "version": "v2",
        "f0": True,
        "feature_dim": 768,
        "frame_rate": 100,
        "hop_16k": 160,
        "pitch_bins": 255,
        "f0_min": 50,
        "f0_max": 1100,
        "spk_count": spk_count,
    }
    meta_part = out_dir / "rvc.json.part"
    meta_dest = out_dir / "rvc.json"
    meta_part.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    os.replace(meta_part, meta_dest)
    print(f"EXPORT rvc.json: PASS ({meta_dest.stat().st_size} bytes)", flush=True)


def _export_contentvec(engine_dir: str, out_dir: Path, torch):
    from fast_rvc.utils import load_embedding

    embed_dir = Path(engine_dir) / "rvc" / "models" / "embedders" / "contentvec"
    if not (embed_dir / "pytorch_model.bin").is_file() or not (embed_dir / "config.json").is_file():
        raise FileNotFoundError("contentvec base files are missing under engine/rvc/models/embedders/contentvec")

    # utils.load_embedding appends rvc/models/embedders/<name> to models_root, matching converter.py (models_dir=engine).
    hubert = load_embedding("contentvec", models_root=engine_dir)
    if hasattr(hubert, "config"):
        hubert.config.output_attentions = False
        hubert.config.output_hidden_states = False
        if getattr(hubert.config, "_attn_implementation", "eager") != "eager" and hasattr(hubert, "set_attn_implementation"):
            hubert.set_attn_implementation("eager")
    hubert = hubert.to("cpu").float().eval()
    for p in hubert.parameters():
        p.requires_grad_(False)

    class ContentVecWrapper(torch.nn.Module):
        def __init__(self, model):
            super().__init__()
            self.model = model

        def forward(self, source):
            return self.model(source)[0]

    wrapper = ContentVecWrapper(hubert).eval()
    dummy_source = torch.zeros(1, 32000, dtype=torch.float32)

    part = out_dir / "contentvec.part.onnx"
    dest = out_dir / "contentvec.onnx"
    with torch.no_grad():
        _onnx_export(
            wrapper,
            (dummy_source,),
            part,
            input_names=["source"],
            output_names=["feats"],
            dynamic_axes={"source": {1: "N"}, "feats": {1: "T50"}},
        )
    os.replace(part, dest)
    print(f"EXPORT contentvec.onnx: PASS ({dest.stat().st_size} bytes)", flush=True)


def _self_check(out_dir: Path):
    try:
        import onnxruntime as ort
    except ImportError:
        print("SELF-CHECK: SKIPPED (onnxruntime not installed)", flush=True)
        return
    import numpy as np

    ok = True
    gen_sess = ort.InferenceSession(str(out_dir / "generator.onnx"), providers=["CPUExecutionProvider"])
    for t in (8, 64):
        feeds = {
            "phone": np.zeros((1, t, 768), dtype=np.float32),
            "phone_lengths": np.array([t], dtype=np.int64),
            "pitch": np.full((1, t), 100, dtype=np.int64),
            "pitchf": np.full((1, t), 220.0, dtype=np.float32),
            "ds": np.array([0], dtype=np.int64),
            "rnd": np.zeros((1, 192, t), dtype=np.float32),
        }
        (audio,) = gen_sess.run(["audio"], feeds)
        good = audio.ndim == 3 and audio.shape[0] == 1 and audio.shape[1] == 1 and audio.shape[2] > 0 and bool(np.isfinite(audio).all())
        ok = ok and good
        print(f"SELF-CHECK generator.onnx T={t}: {'PASS' if good else 'FAIL'} shape={tuple(audio.shape)}", flush=True)

    cv_sess = ort.InferenceSession(str(out_dir / "contentvec.onnx"), providers=["CPUExecutionProvider"])
    for n in (16000, 32000):
        (feats,) = cv_sess.run(["feats"], {"source": np.zeros((1, n), dtype=np.float32)})
        good = feats.ndim == 3 and feats.shape[0] == 1 and feats.shape[1] > 0 and feats.shape[2] == 768 and bool(np.isfinite(feats).all())
        ok = ok and good
        print(f"SELF-CHECK contentvec.onnx N={n}: {'PASS' if good else 'FAIL'} shape={tuple(feats.shape)}", flush=True)

    if not ok:
        raise RuntimeError("ONNX self-check failed")


def export(model_path: str, engine_dir: str, out_dir: str):
    torch = force_safe_torch()
    block_downloads()
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    _export_generator(model_path, out, torch)
    _export_contentvec(engine_dir, out, torch)
    _self_check(out)


def _print_short_error(exc: BaseException):
    import traceback

    msg = " ".join(str(exc).split())[:600]
    print(type(exc).__name__, file=sys.stderr, flush=True)
    print(msg, file=sys.stderr, flush=True)
    for frame in traceback.extract_tb(exc.__traceback__)[-3:]:
        print(f"{frame.filename}:{frame.lineno} {frame.name}", file=sys.stderr, flush=True)


if __name__ == "__main__":
    if len(sys.argv) != 5 or sys.argv[1] != "export":
        print("usage: export_rvc_onnx.py export <model.pth> <engine_dir> <out_dir>", file=sys.stderr)
        sys.exit(2)
    try:
        export(sys.argv[2], sys.argv[3], sys.argv[4])
    except Exception as exc:
        _print_short_error(exc)
        sys.exit(1)
