package com.example.server.utils;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.benjaminwan.ocrlibrary.OcrEngine;
import io.github.mymonstercat.JarFileUtil;
import io.github.mymonstercat.Model;
import io.github.mymonstercat.ocr.config.ParamConfig;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;
import javax.imageio.ImageIO;
import org.slf4j.LoggerFactory;

/** Read paths from stdin. Use tagged replies on stderr because native code logs to stdout. */
public final class PaddleOcrWorker {
  static final String PREFIX = "OCR:";
  private static final String DET = "v6-small-det.onnx";
  private static final String REC = "v6-small-rec.onnx";
  private static final String KEYS = "v6-small-keys.txt";

  private PaddleOcrWorker() {}

  static Process start(int threads) throws IOException {
    String main = PaddleOcrWorker.class.getName();
    String model = selectModel(System.getenv().getOrDefault("OCR_MODEL", "v6"));
    LoggerFactory.getLogger(PaddleOcrWorker.class).info("Starting PaddleOCR model={}", model);
    // A Spring Boot executable jar keeps its classes and dependencies under BOOT-INF.
    boolean packaged =
        PaddleOcrWorker.class.getResource("PaddleOcrWorker.class").getProtocol().equals("jar");
    return new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Dloader.main=" + main,
            "-XX:ErrorFile="
                + Path.of(System.getProperty("java.io.tmpdir"), "frameisle-ocr-%p.log"),
            "-cp",
            System.getProperty("java.class.path"),
            packaged ? "org.springframework.boot.loader.launch.PropertiesLauncher" : main,
            Integer.toString(threads),
            model)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .start();
  }

  static String selectModel(String requested) {
    if ("v4".equals(requested)) return "v4";
    // Older .env files used auto. Require v6 for those installations as well.
    if (!"auto".equals(requested) && !"v6".equals(requested))
      throw new IllegalArgumentException("OCR_MODEL must be auto, v4 or v6");
    for (String name : List.of(DET, REC, KEYS)) {
      if (PaddleOcrWorker.class.getResource("/ocr-v6/" + name) == null)
        throw new IllegalStateException(
            "Missing PP-OCRv6 file " + name + ". Run scripts/prepare-ocr-v6.py and rebuild.");
    }
    return "v6";
  }

  private static Function<String, String> recognizer(String model, int threads) throws IOException {
    // Use the same native loader for both versions. InferenceEngine loads its own library.
    RapidOcrLibrary.load();
    var v4 = Model.ONNX_PPOCR_V4;
    boolean useV6 = "v6".equals(model);
    if (useV6) {
      JarFileUtil.copyFileFromJar("models/" + v4.getClsName(), "/onnx", false, false);
      for (String file : List.of(DET, REC, KEYS))
        JarFileUtil.copyFileFromJar("ocr-v6/" + file, "/onnx", false, false);
    } else {
      JarFileUtil.copyModelsFromJar(v4, false);
    }

    var engine = new OcrEngine();
    engine.initLogger(false, false, false);
    engine.setNumThread(threads);
    if (!engine.initModels(
        v4.getTempDirPath(),
        useV6 ? DET : v4.getDetName(),
        v4.getClsName(),
        useV6 ? REC : v4.getRecName(),
        useV6 ? KEYS : v4.getKeysName())) throw new IOException("Cannot initialize PP-OCR" + model);

    // DBPostProcess thresholds from PP-OCRv6_small_det/inference.yml. Angle detection stays off.
    var params =
        useV6
            ? new ParamConfig(50, 0, 0.45f, 0.2f, 1.4f, false, false)
            : ParamConfig.getDefaultConfig();
    return path ->
        engine
            .detect(
                path,
                params.getPadding(),
                params.getMaxSideLen(),
                params.getBoxScoreThresh(),
                params.getBoxThresh(),
                params.getUnClipRatio(),
                params.isDoAngle(),
                params.isMostAngle())
            .getStrRes();
  }

  public static void main(String[] args) throws IOException {
    var recognize = recognizer(args[1], Integer.parseInt(args[0]));
    try (var input = new BufferedReader(new InputStreamReader(System.in, UTF_8))) {
      String line;
      while ((line = input.readLine()) != null) {
        String path = new String(Base64.getDecoder().decode(line), UTF_8);
        // Never pass an unreadable frame to the native decoder.
        if (ImageIO.read(Path.of(path).toFile()) == null)
          throw new IOException("Invalid OCR frame");
        String text = recognize.apply(path);
        System.err.println(PREFIX + Base64.getEncoder().encodeToString(text.getBytes(UTF_8)));
      }
    }
  }
}
