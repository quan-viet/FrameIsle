package com.example.server.utils;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

class OcrUtilsTest {
  @TempDir Path dir;
  private final OcrUtils ocr = new OcrUtils(2);

  @AfterEach
  void close() {
    ocr.close();
  }

  @Test
  void onlyAnExplicitV4RequestCanSelectV4() {
    assertThrows(IllegalArgumentException.class, () -> PaddleOcrWorker.selectModel("v4"));
    assertThrows(IllegalArgumentException.class, () -> PaddleOcrWorker.selectModel("v7"));
    if (getClass().getResource("/ocr-v6/v6-small-det.onnx") == null) {
      assertThrows(IllegalStateException.class, () -> PaddleOcrWorker.selectModel("auto"));
      assertThrows(IllegalStateException.class, () -> PaddleOcrWorker.selectModel("v6"));
    } else {
      assertEquals("v6", PaddleOcrWorker.selectModel("auto"));
      assertEquals("v6", PaddleOcrWorker.selectModel("v6"));
    }
  }

  @Test
  void rejectsMissingFilesAndRequestsAfterShutdown() throws Exception {
    var missing = dir.resolve("missing.jpg").toFile();
    assertThrows(IllegalArgumentException.class, () -> ocr.recognize(missing));
    ocr.close();
    var image = frame("closed.jpg", "Redis");
    assertThrows(IllegalStateException.class, () -> ocr.recognize(image));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "FRAMEISLE_MEDIA_IT", matches = "1")
  void recognizesFramesInIsolationAndRecoversFromBrokenInput() throws Exception {
    var title = frame("标题 1.jpg", "Spring Boot Redis");
    var code = frame("code.jpg", "ORA-12514");
    var blank = frame("blank.jpg", "");
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = pool.submit(() -> ocr.recognize(title));
      var second = pool.submit(() -> ocr.recognize(code));
      assertEquals("SpringBootRedis", first.get().replace(" ", ""));
      assertEquals("ORA-12514", second.get());
    }
    assertTrue(ocr.recognize(blank).isEmpty());
    String chinese = "数据库连接失败";
    if (new Font(Font.SANS_SERIF, Font.PLAIN, 48).canDisplayUpTo(chinese) == -1) {
      assertEquals(chinese, ocr.recognize(frame("中文.jpg", chinese)).replace(" ", ""));
    }
    File invalid = Files.writeString(dir.resolve("broken.jpg"), "not an image").toFile();
    var failure = assertThrows(IllegalStateException.class, () -> ocr.recognize(invalid));
    assertTrue(failure.getMessage().contains("Invalid OCR frame"), failure::getMessage);
    assertEquals("ORA-12514", ocr.recognize(code));
  }

  private File frame(String name, String text) throws Exception {
    var image = new BufferedImage(660, 150, BufferedImage.TYPE_INT_RGB);
    var g = image.createGraphics();
    try {
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, image.getWidth(), image.getHeight());
      g.setColor(Color.BLACK);
      g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 48));
      g.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      g.drawString(text, 40, 90);
    } finally {
      g.dispose();
    }
    var file = dir.resolve(name).toFile();
    ImageIO.write(image, "jpg", file);
    return file;
  }
}
