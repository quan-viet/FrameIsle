package com.example.server.utils;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.example.server.service.AgentExecutionBudget;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Reuse one PaddleOCR model, isolating native crashes from the application JVM. */
@Component
public class OcrUtils {
  private final ReentrantLock lock = new ReentrantLock(true);
  private final int threads;
  private Process worker;
  private boolean closed;

  public OcrUtils(@Value("${tool.media.threads:1}") int threads) {
    this.threads = threads;
  }

  public String recognize(File image) {
    if (image == null || !image.isFile())
      throw new IllegalArgumentException("OCR image does not exist");
    long deadline =
        System.nanoTime()
            + TimeUnit.MILLISECONDS.toNanos(
                Math.min(120_000, AgentExecutionBudget.remainingMillis()));
    try {
      if (!lock.tryLock(deadline - System.nanoTime(), TimeUnit.NANOSECONDS))
        throw new IllegalStateException("PaddleOCR queue timeout");
      try {
        AgentExecutionBudget.check("OCR");
        Process current = worker();
        var response = new FutureTask<>(() -> exchange(current, image));
        Thread.startVirtualThread(response);
        try {
          return response.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
          // A late reply must never be consumed as the next frame's result.
          stopWorker();
          throw e;
        }
      } finally {
        lock.unlock();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("OCR interrupted", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      throw new IllegalStateException(
          "PaddleOCR failed for " + image.getName() + ": " + cause.getMessage(), cause);
    } catch (IOException | TimeoutException e) {
      throw new IllegalStateException("PaddleOCR failed for " + image.getName(), e);
    }
  }

  private synchronized Process worker() throws IOException {
    if (closed) throw new IllegalStateException("OCR is closed");
    if (worker == null || !worker.isAlive()) worker = PaddleOcrWorker.start(threads);
    return worker;
  }

  private static String exchange(Process process, File image)
      throws IOException, InterruptedException {
    var writer = process.outputWriter(UTF_8);
    writer.write(Base64.getEncoder().encodeToString(image.getAbsolutePath().getBytes(UTF_8)));
    writer.newLine();
    writer.flush();
    var reader = process.errorReader(UTF_8);
    String reason = "";
    String line;
    while ((line = reader.readLine()) != null) {
      if (line.startsWith(PaddleOcrWorker.PREFIX)) {
        byte[] text = Base64.getDecoder().decode(line.substring(PaddleOcrWorker.PREFIX.length()));
        return new String(text, UTF_8).strip();
      }
      // Preserve the JVM's root exception without forwarding unrelated stderr or frame text.
      if (line.startsWith("Exception in thread ") || line.startsWith("Caused by: "))
        reason = ": " + line.substring(0, Math.min(line.length(), 1024));
    }
    throw new IOException("PaddleOCR worker exited with code " + process.waitFor() + reason);
  }

  private synchronized void stopWorker() {
    if (worker != null) worker.destroyForcibly();
    worker = null;
  }

  @PreDestroy
  public synchronized void close() {
    closed = true;
    stopWorker();
  }
}
