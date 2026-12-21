package com.codeit.sb02mplteam2.domain.content.service;

import com.codeit.sb02mplteam2.domain.content.dto.content.ContentResponseDto;
import com.codeit.sb02mplteam2.domain.content.dto.content.ScrollResponseDto;
import com.codeit.sb02mplteam2.domain.content.entity.ContentCategory;
import com.codeit.sb02mplteam2.domain.content.repository.ContentRepository;
import com.codeit.sb02mplteam2.domain.livewatch.redis.RedisLiveWatchParticipantService;
import com.codeit.sb02mplteam2.exception.ErrorCode;
import com.codeit.sb02mplteam2.exception.MplException;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class BasicContentService implements ContentService{

  private final ContentRepository contentRepository;
  private final RedisLiveWatchParticipantService redisService;

  @Override
  @Transactional(readOnly = true)
  public ContentResponseDto findById(Long id) {
    return contentRepository.findByIdWithRoom(id)
        .map(this::replaceWatchCount)
        .orElseThrow(() -> new MplException(ErrorCode.CONTENT_NOT_FOUND));
  }

  @Override
  @Transactional(readOnly = true)
  public List<ContentResponseDto> findAll(Pageable pageable) {
    Page<ContentResponseDto> page = contentRepository.findAllWithRoom(pageable);
    return page.map(this::replaceWatchCount).getContent();
  }

  @Override
  @Transactional(readOnly = true)
  public List<ContentResponseDto> findByCategory(ContentCategory category, Pageable pageable) {
    Page<ContentResponseDto> page =
        contentRepository.findByCategoryWithRoom(category, pageable);
    return page.map(this::replaceWatchCount).getContent();
  }

  @Override
  @Transactional
  @PreAuthorize("hasRole('MANAGER')")
  public void delete(Long id) {
    if (!contentRepository.existsById(id)) {
      throw new MplException(ErrorCode.CONTENT_NOT_FOUND);
    }
    contentRepository.deleteById(id);
  }

  @Override
  @Transactional(readOnly = true)
  public ScrollResponseDto<ContentResponseDto> scroll(
      ContentCategory category,
      LocalDate cursorDate,
      Long cursorId,
      int size
  ) {
    if (cursorDate != null && cursorId == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "cursorDate가 있으면 cursorId도 함께 전달해야 합니다."
      );
    }

    // 조건에 맞는 결과의 처음부터 size + 1개 조회하도록 설정, 추가 1개는 다음 목록 존재 확인용
    Pageable pageable = PageRequest.of(0, size + 1);

    List<ContentResponseDto> rows;

    // 날짜와 ID 모두 없으면 첫 목록 요청, 커서가 있으면 이어서 조회 요청
    if (cursorDate == null && cursorId == null) {
      rows = contentRepository.scrollContentsWithoutCursor(category, pageable);
    } else {
      rows = contentRepository.scrollContents(category, cursorDate, cursorId, pageable);
    }

    // 조회된 콘텐츠를 하나씩 처리해서 각 콘텐츠에 실제 시청자 수를 반영한 DTO 생성, 처리한 DTO를 리스트로 모음
    var replaced = rows.stream()
        .map(this::replaceWatchCount)
        .toList();

    // 요청한 개수보다 더 조회됐다면 다음 목록이 있음
    boolean hasNext = replaced.size() > size;

    // 프론트에 실제로 보낼 콘텐츠 목록 변수
    List<ContentResponseDto> items;

    // 다음 목록이 있다면 확인용으로 더 조회한 1개를 제외하고 앞의 size개만 선택
    // 다음 목록이 없다면 조회한 콘텐츠를 모두 응답 목록으로 사용
    if (hasNext) {
      items = replaced.subList(0, size);
    } else {
      items = replaced;
    }

    // 다음 요청에 쓸 개봉일, ID를 우선 null로 설정
    LocalDate nextCursorDate = null;
    Long nextCursorId = null;

    // 응답할 콘텐츠가 하나라도 있으면 실제 응답 목록의 마지막 콘텐츠를 가져옴
    // 마지막 콘텐츠의 개봉일을 다음 커서로 설정
    // 마지막 콘텐츠의 ID를 다음 커서로 설정
    if (!items.isEmpty()) {
      var last = items.get(items.size() - 1);
      nextCursorDate = last.releaseDate();
      nextCursorId = last.id();
    }

    // 목록, 다음 목록 존재 여부, 다음 요청에 사용할 날짜, ID를 DTO에 담아 컨트롤러로 반환
    return new ScrollResponseDto<>(items, hasNext, nextCursorDate, nextCursorId);
  }

  private ContentResponseDto replaceWatchCount(ContentResponseDto dto) {
    Long watchCount = 0L;
    if (dto.roomId() != null) {
      watchCount = redisService.getParticipantCount(dto.roomId()).longValue();
    }
    return new ContentResponseDto(
        dto.id(),
        dto.title(),
        dto.description(),
        dto.category(),
        dto.imageUrl(),
        dto.totalRating(),
        dto.reviewCount(),
        watchCount,
        dto.runtime(),
        dto.roomId(),
        dto.releaseDate()
    );
  }
}
