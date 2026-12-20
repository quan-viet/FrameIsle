package com.example.server.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.server.dto.*;
import com.example.server.utils.OcrUtils;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ImageSearchServiceTest {
  @Test
  void noteTargetComesFromNumberedContent() {
    String instruction = "老师在哪讲过第 2 条？";
    assertEquals("大量不同键同时过期", ImageSearchService.selectText("1.单个热点键过期\n2.大量不同键同时过期", instruction));
    assertEquals("单个热点键过期", ImageSearchService.selectText("①大量不同键同时过期 ②单个热点键过期", "帮我找第二条"));
    assertEquals("", ImageSearchService.selectText("只有一段话", instruction));
    assertFalse(ImageSearchService.hasConditions(instruction));
    assertTrue(ImageSearchService.hasConditions("补充条件是热点键过期"));
  }

  @Test
  void topicAloneDoesNotSupportASpecificQuestion() {
    var query =
        new VideoRetrievalIntent("Redis AOF 刷盘策略", List.of("Redis", "AOF", "刷盘策略"), List.of());
    var hit = new VideoEvidenceHit(0, 1000, "ASR", "AOF 刷盘策略", "Redis 的缓存穿透", List.of());
    assertTrue(ImageSearchService.supported(List.of(hit), query, query.semanticQuery()).isEmpty());
  }

  @Test
  void quotesComeFromSegmentsAndOnlyAdjacentDuplicatesMerge() {
    var query = new VideoRetrievalIntent("二叉树前序遍历", List.of("前序遍历"), List.of());
    var result =
        ImageSearchService.supported(
            List.of(
                new VideoEvidenceHit(0, 60000, "OCR", "摘要", "", List.of("前序遍历：根左右")),
                new VideoEvidenceHit(60000, 120000, "OCR", "摘要", "", List.of("前序遍历：根左右")),
                new VideoEvidenceHit(120000, 180000, "ASR", "摘要", "前序遍历先访问根节点", null),
                new VideoEvidenceHit(210000, 240000, "OCR", "摘要", "", List.of("前序遍历：根左右")),
                new VideoEvidenceHit(240000, 300000, "ASR", "摘要", "前序遍历举例", null)),
            query,
            query.semanticQuery());
    assertEquals(3, result.size());
    assertEquals(0, result.getFirst().startMs());
    assertEquals(120000, result.getFirst().endMs());
    assertEquals("前序遍历：根左右", result.getFirst().quote());
    assertEquals("OCR", result.getFirst().source());
    assertEquals(210000, result.getLast().startMs());
  }

  @Test
  void primaryConceptRanksAheadOfSecondaryConditionNoise() {
    var query =
        new VideoRetrievalIntent(
            "热门商品缓存到期并发回源", List.of("缓存击穿", "热点键", "过期", "回源"), List.of("商品", "过期"));
    var secondaryNoise =
        new VideoEvidenceHit(
            180000, 240000, "ASR+OCR", "摘要", "许多不同商品同时过期一起回源", List.of("大批商品同时过期"));
    var primaryExplanation =
        new VideoEvidenceHit(120000, 180000, "ASR", "摘要", "第二种问题叫缓存击穿，压力来自同一个热点键上的并发回源", List.of());
    var result =
        ImageSearchService.supported(
            List.of(secondaryNoise, primaryExplanation), query, query.semanticQuery());
    assertEquals(2, result.size());
    assertEquals(120000, result.getFirst().startMs());
    assertTrue(result.getFirst().reason().contains("缓存击穿"));
  }

  @Test
  void noEvidenceTriggersOnlyOneRewriteWithoutRepeatingOcrOrChunking() throws Exception {
    var checkpoints = mock(AgentCheckpointService.class);
    var ocr = mock(OcrUtils.class);
    var courses = mock(LongVideoContextService.class);
    var retrieval = mock(VideoEvidenceRetrievalService.class);
    var service =
        new ImageSearchService(checkpoints, ocr, courses, retrieval, mock(AgentTelemetry.class));
    var bytes = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", bytes);
    var image = new MockMultipartFile("image", "note.png", "image/png", bytes.toByteArray());
    assertEquals("NOT_READY", service.locate(42L, image, "").status());
    verifyNoInteractions(ocr, retrieval);
    var segments = List.of(new VideoContext.VideoSegment(0, 1000, "本节课讲解缓存故障", null, null));
    when(checkpoints.loadContext(42L)).thenReturn(new VideoContext("course", "", segments));
    when(ocr.recognize(any())).thenReturn("如何设置持久化策略");
    when(retrieval.imageIntent(anyString()))
        .thenReturn(new VideoRetrievalIntent("持久化", List.of("持久化"), List.of()));
    var result = service.locate(42L, image, "");
    assertEquals("NO_MATCH", result.status());
    assertTrue(result.results().isEmpty());
    verify(ocr).recognize(any());
    verify(courses).resolveChunks(42L, segments);
    verify(retrieval, times(2)).imageIntent(anyString());
    verify(retrieval, times(2)).search(eq(42L), any(VideoRetrievalIntent.class), anyList());
  }
}
