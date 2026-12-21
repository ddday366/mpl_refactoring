package com.codeit.sb02mplteam2.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.codeit.sb02mplteam2.domain.content.dto.content.ContentResponseDto;
import com.codeit.sb02mplteam2.domain.content.dto.content.ScrollResponseDto;
import com.codeit.sb02mplteam2.domain.content.entity.Content;
import com.codeit.sb02mplteam2.domain.content.entity.ContentCategory;
import com.codeit.sb02mplteam2.domain.content.repository.ContentRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
public class ContentScrollIntegrationTest {
  // 전체 페이지를 조회했을 때 모든 콘텐츠가 한 번씩 나오는지 검증
  // 먼저 데이터 객체랑 저장할 메서드부터 준비
  // 데이터를 여러 페이지 조회하게 한 페이지에 들어갈 개수보다 많이 준비
  // size 는 한 페이지에 최대 몇 건을 반환할지 정하는 값

  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private ContentRepository contentRepository;

  @Autowired
  private ObjectMapper objectMapper;

  @Test
  void contentScrollIntegrationTest() throws Exception {

    // 객체 생성
    // 한 페이지에 최대 2건이라 다음 페이지에도 누락없이 가져오는지 확인을 위해 같은 날짜 3건
    Content content1 = new Content(
        "content1",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1001",
        LocalDate.of(2026, 10, 20),
        5.0
        );

    Content content2 = new Content(
        "content2",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1002",
        LocalDate.of(2026, 10, 20),
        5.0
    );

    Content content3 = new Content(
        "content3",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1003",
        LocalDate.of(2026, 10, 20),
        5.0
    );

    Content content4 = new Content(
        "content4",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1004",
        LocalDate.of(2026, 10, 18),
        5.0
    );

    Content content5 = new Content(
        "content5",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1005",
        null,
        5.0
    );

    Content content6 = new Content(
        "content6",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1006",
        null,
        5.0
    );

    Content content7 = new Content(
        "content7",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1007",
        null,
        5.0
    );

    Content content8 = new Content(
        "content8",
        "description",
        ContentCategory.MOVIE,
        "https://example.com/test-image.jpg",
        120,
        "TMDB",
        "1008",
        LocalDate.of(2026, 9, 18),
        5.0
    );

    // 객체 DB 저장
    contentRepository.save(content1);
    contentRepository.save(content2);
    contentRepository.save(content3);
    contentRepository.save(content4);
    contentRepository.save(content5);
    contentRepository.save(content6);
    contentRepository.save(content7);
    contentRepository.save(content8);

    // 사이즈 설정 및 첫 페이지 조회, result 객체에 요청 처리 결과 보관
    MvcResult result = mockMvc.perform(
        get("/api/contents/scroll")
            .param("size", "2")
    ).andExpect(status().isOk())
        .andReturn();

    // 응답 JSON 을 String 으로 변환
    String JsonResult = result.getResponse().getContentAsString();

    // JSON 문자열을 DTO로 변환
    // Jackson 이라는 JSON 처리하는 라이브러리에 있는 objectMapper 클래스의 메서드를 사용
    // objectMapper : JSON 과 자바 객체 사이의 변환 담당
    // readValue() : JSON 을 읽어서 지정한 자바 타입의 객체를 만드는 메서드
    ScrollResponseDto<ContentResponseDto> response = objectMapper.readValue(
        JsonResult,
        new TypeReference<ScrollResponseDto<ContentResponseDto>>() {}
    );

    // 콘텐츠의 ID 모으기
    // 응답 JSON 의 item(콘텐트 필드 DTO) 를 contentDtoItems 변수에 저장
    // 각 item 들을 하나씩 꺼내서 item 변수에 담은 뒤 id만 꺼내서 추가
    List<Long> contentIds = new ArrayList<>();

    List<ContentResponseDto> contentDtoItems = response.items();

    for (ContentResponseDto item : contentDtoItems) {
      contentIds.add(item.id());
    }

    int pageCount = 1;

    // hasNext == true 라면 응답의 날짜, ID를 다음 요청에 전달
    while (response.hasNext()) {

      assertTrue(pageCount < 4, "최대 4페이지를 초과했습니다.");

      // 프론트 역할로 백엔드 요청 할 필드 값 설정
      MockHttpServletRequestBuilder nextRequest = get("/api/contents/scroll")
          .param("size", "2")
          .param("cursorId", response.nextCursorId().toString());

      // 커서 날짜가 null 이면 ID만 보내서 null 개봉일 구간 이어서 조회
      // 커서 날짜 : 이전 페이지에서 마지막으로 받은 콘텐츠 개봉일
      if (response.nextCursorDate() != null) {
        nextRequest.param("cursorDate", response.nextCursorDate().toString());
      }

      // 프론트 역할로 준비한 필드 값을 백엔드에 요청 실행
      MvcResult nextResult = mockMvc.perform(nextRequest)
          .andExpect(status().isOk())
          .andReturn();

      String nextJsonResult = nextResult.getResponse().getContentAsString();

      response = objectMapper.readValue(
          nextJsonResult,
          new TypeReference<ScrollResponseDto<ContentResponseDto>>() {}
      );

      List<ContentResponseDto> nextContentDtoItems = response.items();

      for (ContentResponseDto item : nextContentDtoItems) {
        contentIds.add(item.id());
      }

      pageCount++;
    }

    // 8개 콘텐츠 ID 와 contentIds 비교
    List<Long> expectedIds = List.of(
        content1.getId(),
        content2.getId(),
        content3.getId(),
        content4.getId(),
        content5.getId(),
        content6.getId(),
        content7.getId(),
        content8.getId()
    );

    // 기대 ID와 콘텐츠 ID랑 비교
    assertTrue(contentIds.containsAll(expectedIds));

    // 개수 같은지
    Set<Long> contentIdSet = new HashSet<>(contentIds);
    assertEquals(contentIds.size(), contentIdSet.size());

    // 불필요한 ID 있는지
    assertTrue(expectedIds.containsAll(contentIds));
  }

}
