package com.codeit.sb02mplteam2.domain.content.batch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.codeit.sb02mplteam2.domain.content.dto.content.ContentRow;
import com.codeit.sb02mplteam2.domain.content.dto.tmdb.TmdbMovieDto;
import com.codeit.sb02mplteam2.domain.content.repository.BatchWatermarkRepository;
import com.codeit.sb02mplteam2.domain.content.repository.ContentRepository;
import com.codeit.sb02mplteam2.domain.content.service.TmdbService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@SpringBatchTest
@ActiveProfiles("test")
@Import(BatchSchemaInitConfig.class)
public class TmdbBatchRestartTest {

  // Job 실행 (실행 버튼)
  @Autowired
  private JobLauncherTestUtils jobLauncherTestUtils;

  // 실행할 실제 Job 객체 - 하나의 배치 작업 전체 (실행 대상)
  @Autowired
  private Job importTmdbJob;

  // 성공/실패 후 날짜 확인
  @Autowired
  private BatchWatermarkRepository batchWatermarkRepository;

  // 컨텐츠 최종 중복/누락 확인
  @Autowired
  private ContentRepository contentRepository;

  // 특정 페이지에서 강제 장애 발생
  @MockitoBean
  private TmdbService tmdbService;

  @MockitoBean(name = "tmdbContentWriter")
  private ItemWriter<ContentRow> contentWriter;

  @Test
  void batchRestart() throws Exception {

    // 아직 실패 안 했는지 - 상태
    AtomicBoolean failOnce = new AtomicBoolean(true);

    // 재시작이 실제 저장 page 부터 됐는지 기록용
    List<Integer> calledPages = new ArrayList<>();

    // page 1~5면 정상데이터 반환
    // page 6이면 Exception 발생
    when(tmdbService.getTmdbMovies(any(), anyInt(), any()))
        // 조건과 행동을 정하는 문법 (getTmdbMovies 가 실제로 호출됐을 때 실행되는 코드)
        .thenAnswer(invocation -> {
          int page = invocation.getArgument(1);

          calledPages.add(page);

          if (page == 6 && failOnce.getAndSet(false)) {
            throw new RuntimeException("강제 장애");
          }

          List<TmdbMovieDto> testData = new ArrayList<>();

          for (int i = 0; i < 20; i++) {
            testData.add(
                new TmdbMovieDto(
                    (long) (page * 100 + i),
                    "test-title-" + i,
                    "test-overview",
                    "2026-09-25",
                    "/test.jpg",
                    1.0
                )
            );
          }

          return testData;
        });

    // 어떤 Job을 실행할지 지정
    jobLauncherTestUtils.setJob(importTmdbJob);

    // Job에 넘길 파라미터 생성
    JobParameters parameters =
        new JobParametersBuilder()
            .addString("category", "MOVIE")
            .addLong("maxPages", 10L)
            .addLong("rateLimitMs", 1L)
            .toJobParameters();

    // 실제 Job 실행
    JobExecution firstExecution =
        jobLauncherTestUtils.launchJob(parameters);

    // 첫 Job 실행이 실패했는지 확인
    assertEquals(BatchStatus.FAILED, firstExecution.getStatus());

    // 첫 실행 Job 안의 step을 꺼내서 체크포인트(page가 6인지, targetDate 저장됐는지) 확인
    StepExecution moviesStepExecution = firstExecution.getStepExecutions()
        .stream()
        .filter(step -> step.getStepName().equals("importTmdbMoviesStep"))
        .findFirst()
        .orElseThrow();

    ExecutionContext context = moviesStepExecution.getExecutionContext();

    assertEquals(6, context.getInt("tmdb.movies.page"));
    assertNotNull(context.getString("tmdb.movies.targetDate"));

    calledPages.clear();

    // Job 다시 실행
    JobExecution secondExecution =
        jobLauncherTestUtils.launchJob(parameters);

    assertEquals(BatchStatus.COMPLETED, secondExecution.getStatus());

    // 재시작이 실제 저장 page 부터 됐는지 확인
    assertEquals(6, calledPages.get(0));
  }
}
