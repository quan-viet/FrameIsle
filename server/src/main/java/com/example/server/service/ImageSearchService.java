package com.example.server.service;

import com.example.server.common.ErrorCode;
import com.example.server.dto.VideoChunk;
import com.example.server.dto.VideoEvidenceHit;
import com.example.server.dto.VideoRetrievalIntent;
import com.example.server.exception.BusinessException;
import com.example.server.utils.OcrUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/** 图片只存活于本次请求。沿用课程的证据排序，时间只取自课堂原片。 */
@Service
public class ImageSearchService {
  public record Clip(long startMs, long endMs, String source, String quote, String reason) {}

  public record Result(String status, String message, List<Clip> results, String questionContext) {}

  private static final Pattern ITEM = Pattern.compile("第\\s*([0-9一二三四五六七八九十]+)\\s*[条题点项问]");
  private static final Pattern LABEL =
      Pattern.compile("(?m)(?:^|\\s)[（(]?([0-9]{1,2}|[一二三四五六七八九十])\\s*[）)、.．:：](?!\\d)");
  private static final Pattern GENERIC =
      Pattern.compile("(视频|老师|课堂|讲解|题目|图片|笔记|例题|问题|条件|数据|课程|知识点|概念|分析|内容|方法|第.条|查找|学习)");
  private final AgentCheckpointService checkpoints;
  private final OcrUtils ocr;
  private final LongVideoContextService courses;
  private final VideoEvidenceRetrievalService retrieval;
  private final AgentTelemetry telemetry;

  public ImageSearchService(
      AgentCheckpointService checkpoints,
      OcrUtils ocr,
      LongVideoContextService courses,
      VideoEvidenceRetrievalService retrieval,
      AgentTelemetry telemetry) {
    this.checkpoints = checkpoints;
    this.ocr = ocr;
    this.courses = courses;
    this.retrieval = retrieval;
    this.telemetry = telemetry;
  }

  public Result locate(Long mediaId, MultipartFile image, String instruction) {
    var context = checkpoints.loadContext(mediaId);
    if (context == null || context.segments().isEmpty())
      return new Result("NOT_READY", "课程仍在解析，请稍后再试。", List.of(), "");
    String trace = telemetry.start(mediaId, "图片找课");
    telemetry.bind(trace);
    try (var ignored = AgentExecutionBudget.open(90000)) {
      String text = selectText(recognize(image), instruction);
      boolean supplement = text.replaceAll("[^\\p{L}\\p{N}]", "").length() < 3;
      if (supplement && !hasConditions(instruction)) return needsInput();
      String question = supplement ? instruction : text.substring(0, Math.min(text.length(), 2000));
      if (!supplement && !instruction.isBlank()) question += "\n学生的需求：" + instruction;
      Long index = context.coverage().degraded() ? null : mediaId;
      List<VideoChunk> chunks = null;
      String warning = (supplement ? "图片内容不足，本次按补充文字查找。" : "") + context.coverage().warning();
      for (int attempt = 0; attempt < 2; attempt++) {
        AgentExecutionBudget.check("图片定位");
        String prompt =
            (attempt == 0 ? "图片找课，定位对应的课堂讲解。\n" : "图片找课补检：用具体知识点的同义表达改写检索词，保留题目条件。\n") + question;
        var intent = retrieval.imageIntent(prompt);
        if (intent.semanticQuery().isBlank()) return needsInput();
        if (chunks == null) chunks = courses.resolveChunks(index, context.segments());
        var hits = retrieval.search(index, intent, chunks);
        var clips = supported(hits, intent, question);
        telemetry.increment(trace, "imageSearchRounds", 1);
        if (!clips.isEmpty()) return new Result("MATCHED", warning, clips, question);
      }
      String message =
          context.coverage().degraded()
              ? "在现有证据中未找到讲解。" + context.coverage().warning()
              : "这节课里没有找到相关讲解。可换个说法，或选择另一节课。";
      return new Result(
          "NO_MATCH", (supplement ? "图片内容不足，本次按补充文字查找。" : "") + message, List.of(), question);
    } finally {
      telemetry.flush(trace);
      telemetry.clear();
    }
  }

  private String recognize(MultipartFile image) {
    if (image.isEmpty() || image.getSize() > 10L * 1024 * 1024)
      throw new IllegalArgumentException("请选择一张不超过 10 MB 的图片");
    try (var stream = image.getInputStream();
        var in = new MemoryCacheImageInputStream(stream)) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw new IllegalArgumentException("请使用 PNG 或 JPEG 图片");
      var reader = readers.next();
      try {
        reader.setInput(in);
        if (!List.of("png", "jpeg").contains(reader.getFormatName().toLowerCase(Locale.ROOT)))
          throw new IllegalArgumentException("请使用 PNG 或 JPEG 图片");
        long width = reader.getWidth(0), height = reader.getHeight(0);
        if (width < 1 || height < 1 || width > 10000 || height > 10000 || width * height > 20000000)
          throw new IllegalArgumentException("图片尺寸不合适，请截取题目区域后再试");
        var pixels = reader.read(0);
        Path file = Files.createTempFile("frameisle-question-", ".png");
        try {
          if (!ImageIO.write(pixels, "png", file.toFile()))
            throw new IOException("PNG writer unavailable");
          try {
            return ocr.recognize(file.toFile()).strip();
          } catch (RuntimeException e) {
            AgentExecutionBudget.propagateCancellation(e);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "图片识别服务暂不可用，请稍后重试");
          }
        } finally {
          Files.deleteIfExists(file);
        }
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      throw new BusinessException(ErrorCode.UNPROCESSABLE, "图片读取失败，请重新上传清晰截图");
    }
  }

  private static Result needsInput() {
    return new Result("NEEDS_INPUT", "没看清题目或指定条目。请换一张清晰图片，或补充题号和关键条件。", List.of(), "");
  }

  static boolean hasConditions(String input) {
    String extra =
        ITEM.matcher(input)
            .replaceAll("")
            .replaceAll(
                "老师|这道题|这张图|这题|在哪[里儿]?|什么|时候|对应|讲过|讲解|视频|片段|时间戳|请|帮我|找到|查找|一下|相关|内容|笔记|看看|这课|怎么|解答|[的啊吗呢了]",
                "")
            .replaceAll("[^\\p{L}\\p{N}]", "");
    return extra.length() >= 4;
  }

  // 有明确的编号才按条目切分。不能把“第 2 条”当作课程检索词。
  static String selectText(String text, String instruction) {
    text =
        Pattern.compile("[①-⑩]")
            .matcher(text)
            .replaceAll(m -> "\n" + (m.group().charAt(0) - '①' + 1) + "、");
    Matcher requested = ITEM.matcher(instruction);
    if (!requested.find()) return text;
    String target = number(requested.group(1));
    if (requested.find()) return "";
    Matcher labels = LABEL.matcher(text);
    int start = -1;
    while (labels.find()) {
      if (start >= 0) return text.substring(start, labels.start()).strip();
      if (number(labels.group(1)).equals(target)) start = labels.end();
    }
    return start < 0 ? "" : text.substring(start).strip();
  }

  private static String number(String token) {
    int i = "零一二三四五六七八九十".indexOf(token);
    return i > 0 ? Integer.toString(i) : token;
  }

  private record Candidate(Clip clip, boolean primary, int matchedTerms) {
    boolean beats(Candidate other) {
      if (primary != other.primary) return primary;
      return matchedTerms > other.matchedTerms;
    }
  }

  /** 只接受原文可核对的关键词，不以向量分数代替依据，不按命中再次查询。 */
  static List<Clip> supported(
      List<VideoEvidenceHit> hits, VideoRetrievalIntent intent, String question) {
    var terms =
        Stream.concat(intent.keywords().stream(), intent.visualKeywords().stream())
            .map(String::strip)
            .filter(t -> t.length() >= 2 && t.length() <= 60 && !GENERIC.matcher(t).matches())
            .distinct()
            .toList();
    if (terms.isEmpty()) return List.of();
    // 若题干与检索规划中都出现了多个专名，不能只因命中其中的课程名就给时间。
    var names =
        Pattern.compile("(?i)(?<![a-z])([a-z][a-z0-9+#]{1,})(?![a-z])")
            .matcher(question)
            .results()
            .map(m -> m.group().toLowerCase(Locale.ROOT))
            .filter(t -> terms.stream().anyMatch(term -> term.toLowerCase(Locale.ROOT).contains(t)))
            .distinct()
            .toList();
    List<Candidate> candidates = new ArrayList<>();
    for (var hit : hits) {
      Candidate best = excerpt(hit, "ASR", hit.transcript(), terms, names);
      if (hit.ocrTexts() != null) {
        for (String line : hit.ocrTexts()) {
          Candidate ocrCandidate = excerpt(hit, "OCR", line, terms, names);
          if (ocrCandidate != null && (best == null || ocrCandidate.beats(best))) {
            best = ocrCandidate;
          }
        }
      }
      if (best == null) continue;
      Clip clip = best.clip();
      boolean merged = false;
      for (int i = 0; i < candidates.size(); i++) {
        Candidate existing = candidates.get(i);
        Clip old = existing.clip();
        if (clip.startMs() <= old.endMs()
            && old.startMs() <= clip.endMs()
            && clip.source().equals(old.source())
            && clip.quote().equals(old.quote())) {
          candidates.set(
              i,
              new Candidate(
                  new Clip(
                      Math.min(old.startMs(), clip.startMs()),
                      Math.max(old.endMs(), clip.endMs()),
                      old.source(),
                      old.quote(),
                      old.reason()),
                  existing.primary() || best.primary(),
                  Math.max(existing.matchedTerms(), best.matchedTerms())));
          merged = true;
          break;
        }
      }
      if (!merged) candidates.add(best);
    }
    candidates.sort(
        Comparator.comparing(Candidate::primary)
            .reversed()
            .thenComparing(Comparator.comparingInt(Candidate::matchedTerms).reversed()));
    return candidates.stream().limit(3).map(Candidate::clip).toList();
  }

  private static Candidate excerpt(
      VideoEvidenceHit hit, String source, String raw, List<String> terms, List<String> names) {
    if (raw == null || raw.isBlank()) return null;
    String lower = raw.toLowerCase(Locale.ROOT);
    List<String> found =
        terms.stream().filter(t -> lower.contains(t.toLowerCase(Locale.ROOT))).toList();
    if (found.isEmpty()) return null;
    boolean primary = found.contains(terms.getFirst());
    if (!primary
        && found.stream()
            .noneMatch(a -> found.stream().anyMatch(b -> !a.contains(b) && !b.contains(a))))
      return null;
    if (names.size() > 1
        && found.stream().allMatch(t -> names.contains(t.toLowerCase(Locale.ROOT)))
        && found.size() < 2) return null;
    String key =
        primary
            ? terms.getFirst()
            : found.stream().max(Comparator.comparingInt(String::length)).orElseThrow();
    int start =
        Math.min(raw.length(), Math.max(0, lower.indexOf(key.toLowerCase(Locale.ROOT)) - 50));
    String quote = raw.substring(start, Math.min(raw.length(), start + 158)).strip();
    String evidence =
        found.stream()
            .filter(
                t ->
                    !t.equals(key)
                        && !key.contains(t)
                        && !t.contains(key)
                        && quote.toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT)))
            .findFirst()
            .map(other -> "「" + key + "」与「" + other + "」")
            .orElse("「" + key + "」");
    return new Candidate(
        new Clip(
            hit.startMs(),
            hit.endMs(),
            source,
            quote,
            (source.equals("OCR") ? "课件" : "老师") + "提到了题目涉及的" + evidence),
        primary,
        found.size());
  }
}
