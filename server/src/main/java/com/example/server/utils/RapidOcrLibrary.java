package com.example.server.utils;

import io.github.mymonstercat.JarFileUtil;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class RapidOcrLibrary {
  // lib/libRapidOcr.so from rapidocr-onnx-linux-x86_64:1.2.2 only.
  private static final String LINUX_122_SHA256 =
      "755eb4cf7da516c6f4c09a9e958f6ed3b7701a1a96515be2aaa6d8b8c1c7e60a";

  private RapidOcrLibrary() {}

  static void load() throws IOException {
    String resource = "lib/" + System.mapLibraryName("RapidOcr");
    if (!"Linux".equals(System.getProperty("os.name"))) {
      JarFileUtil.copyFileFromJar(resource, "/onnx", true, false);
      return;
    }

    // glibc 2.41+ rejects dlopen of libraries requesting an executable stack. Fix only
    // this worker's private copy, leaving the dependency and any shared cache untouched.
    var library = Files.createTempFile("frameisle-rapidocr-", ".so");
    try (var input = RapidOcrLibrary.class.getResourceAsStream("/" + resource)) {
      if (input == null) throw new IOException("Missing RapidOCR native library: " + resource);
      var digest = MessageDigest.getInstance("SHA-256");
      try (var output = FileChannel.open(library, StandardOpenOption.WRITE)) {
        new DigestInputStream(input, digest).transferTo(Channels.newOutputStream(output));
        if (LINUX_122_SHA256.equals(HexFormat.of().formatHex(digest.digest()))) {
          // ELF64 header + six program headers + p_flags offset in PT_GNU_STACK.
          // Clear PF_X (rwx -> rw) just as execstack -c would.
          output.write(ByteBuffer.wrap(new byte[] {6}), 64 + 6 * 56 + 4);
        }
      }
      System.load(library.toString());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    } finally {
      Files.deleteIfExists(library);
    }
  }
}
