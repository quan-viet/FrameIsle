"""Prepare pinned PaddleOCR Small models before Maven packaging. No runtime Python dependency."""

import hashlib
import io
import tarfile
from pathlib import Path
from urllib.request import urlopen

import onnx
import yaml

BASE = "https://paddle-model-ecology.bj.bcebos.com/paddlex/official_inference_model/paddle3.0.0"
DEST = Path(__file__).resolve().parents[1] / "server/src/main/resources/ocr-v6"
SHA256 = {
    "det": "d218f6fbf0f1c23d2161bd6ac7f5eaa6104fa89955c09290497e31008e2618e4",
    "rec": "d267ab077a44a0eedb1ea8f8c542d263f211de8e9d7a029bf9fcfff7e5a88fb1",
}


def download(stage):
    name = f"PP-OCRv6_small_{stage}_onnx_infer"
    with urlopen(f"{BASE}/{name}.tar", timeout=90) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != SHA256[stage]:
        raise ValueError(f"{name}: unexpected archive checksum")
    with tarfile.open(fileobj=io.BytesIO(data)) as archive:
        model = archive.extractfile(f"{name}/inference.onnx").read()
        config = yaml.safe_load(archive.extractfile(f"{name}/inference.yml"))
    onnx.checker.check_model(model, full_check=True)
    return model, config


def main():
    det, _ = download("det")
    rec, config = download("rec")
    # RapidOCR Java's bundled runtime accepts IR 8. The pinned opset-14 graph
    # uses no IR 9/10 features. Reject any changes outside the IR declaration.
    model = onnx.load_model_from_string(det)
    model.ir_version = 8
    compatible = model.SerializeToString()
    if det[:2] != b"\x08\x0a" or compatible != b"\x08\x08" + det[2:]:
        raise ValueError("Unexpected changes to detector graph or weights")
    onnx.checker.check_model(compatible, full_check=True)

    labels = config["PostProcess"]["character_dict"]
    if len(labels) != 18708 or " " in labels:
        raise ValueError("Unexpected CTC dictionary; RapidOCR appends its own space")
    DEST.mkdir(parents=True, exist_ok=True)
    (DEST / "v6-small-keys.txt").write_bytes(("\n".join(labels) + "\n").encode())
    (DEST / "v6-small-rec.onnx").write_bytes(rec)
    (DEST / "v6-small-det.onnx").write_bytes(compatible)
    print(f"Prepared PP-OCRv6 Small in {DEST}")


if __name__ == "__main__":
    main()
