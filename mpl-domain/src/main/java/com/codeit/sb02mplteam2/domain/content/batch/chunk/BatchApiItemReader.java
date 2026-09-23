package com.codeit.sb02mplteam2.domain.content.batch.chunk;

import com.codeit.sb02mplteam2.domain.content.entity.BatchWatermark;
import com.codeit.sb02mplteam2.domain.content.repository.BatchWatermarkRepository;
import java.time.LocalDate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.repository.persistence.StepExecution;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.ItemStreamReader;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

@Slf4j
public class BatchApiItemReader<T> implements ItemStreamReader<T> {
// 실제 Reader 동작 수행

  @FunctionalInterface
  public interface PageFetcher<T> {
    List<T> fetchPage(int page, LocalDate targetDate) throws Exception;
  }

  private final PageFetcher<T> fetcher;
  private final String taskKey;
  private final BatchWatermarkRepository watermarkRepository;

  private final Deque<T> buffer = new ArrayDeque<>();

  private int page = 1;
  private int maxPages = Integer.MAX_VALUE;
  private int rateLimitMs = 0;
  private boolean finished = false;

  private LocalDate targetDate;

  public BatchApiItemReader(PageFetcher<T> fetcher,
      String taskKey,
      BatchWatermarkRepository watermarkRepository) {
    if (fetcher == null) throw new IllegalArgumentException("fetcher");
    if (taskKey == null || taskKey.isBlank()) throw new IllegalArgumentException("taskKey");
    this.fetcher = fetcher;
    this.taskKey = taskKey;
    this.watermarkRepository = watermarkRepository;
  }

  public void setMaxPages(int maxPages) {
    if (maxPages > 0) this.maxPages = maxPages;
  }

  public void setRateLimitMs(int rateLimitMs) {
    if (rateLimitMs >= 0) this.rateLimitMs = rateLimitMs;
  }

  @Override
  public void open(ExecutionContext context) {
    // 날짜 결정 및 복원
    this.finished = false;
    this.buffer.clear();

    if (context.containsKey(taskKey + ".page")) {
      page = context.getInt(taskKey + ".page");
      targetDate = LocalDate.parse(
          context.getString(taskKey + ".targetDate")
      );

      log.info("[reader:{}] 체크포인트 복원 -> page={}, targetDate={}", taskKey, page, targetDate);

    } else {
      page = 1;

      BatchWatermark wm = watermarkRepository.findById(taskKey).orElse(null);

      if (wm == null) {
        targetDate = LocalDate.now().minusDays(2);
      } else {
        targetDate = wm.getLastProcessedDate().plusDays(1);
      }

      log.info("[reader:{}] 신규 실행 -> page={}, targetDate={}",
          taskKey, page, targetDate);
    }
  }

  @Override
  public T read() throws Exception {
    if (finished) {
      return null;
    }

    if (buffer.isEmpty()) {
      if (page > maxPages) {
        log.info("[reader:{}] maxPages={} 초과 → 종료", taskKey, maxPages);
        finished = true;
        return null;
      }

      if (rateLimitMs > 0) {
        try {
          Thread.sleep(rateLimitMs);
        } catch (InterruptedException ignored) {
        }
      }

      List<T> pageItems = fetcher.fetchPage(page, targetDate);
      if (pageItems == null || pageItems.isEmpty()) {
        log.info("[reader:{}] page={} (date={}) → 빈 리스트 반환", taskKey, page, targetDate);
        finished = true;
        return null;
      }

      buffer.addAll(pageItems);
      page++;
    }

    return buffer.pollFirst();
    // 맨 앞 데이터를 꺼내서 반환하고, 동시에 그 데이터를 버퍼에서 삭제함
    // DTO 반환을 Proccesor -> Writer 로 넘겨서 DB에 저장
  }

  @Override
  public void update(ExecutionContext context) {
    if (context != null) {
      int toSave;
      if (buffer.isEmpty()) {
        toSave = page;
      } else {
        toSave = page - 1;
      }
      context.putInt(taskKey + ".page", toSave);
      context.putString(taskKey + ".targetDate", targetDate.toString());

      log.debug("[reader:{}] 페이지 저장 page={}", taskKey, toSave);
      log.debug("[reader:{}] 수집날짜 저장 targetDate={}", taskKey, targetDate);
    }
  }

  @Override
  public void close() {
    buffer.clear();
    finished = false;
  }

  public void updateLastCollectionDate(StepExecution stepExecution) {
    if (stepExecution.getStatus() == BatchStatus.COMPLETED) {
      // 조회 -> 수정 -> 저장
      watermarkRepository.findById(taskKey).ifPresent(wm -> {
        wm.updateLastProcessedDate(targetDate);
        watermarkRepository.save(wm);
      });
    }
  }
}