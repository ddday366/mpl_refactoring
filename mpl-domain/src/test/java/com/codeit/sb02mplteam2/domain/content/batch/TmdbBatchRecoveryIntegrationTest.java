package com.codeit.sb02mplteam2.domain.content.batch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.codeit.sb02mplteam2.domain.content.dto.tmdb.TmdbMovieDto;
import com.codeit.sb02mplteam2.domain.content.repository.BatchWatermarkRepository;
import com.codeit.sb02mplteam2.domain.content.repository.ContentRepository;
import com.codeit.sb02mplteam2.domain.content.service.TmdbService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@Slf4j
@SpringBootTest
@SpringBatchTest
@ActiveProfiles({"test", "test-postgres"})
public class TmdbBatchRecoveryIntegrationTest {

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

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @Test
  void batchRecoveryAndDataIntegrity() throws Exception {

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

          if (page == 329 && failOnce.getAndSet(false)) {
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
            .addLong("maxPages", 500L)
            .addLong("rateLimitMs", 1L)
            .addString("testRunId", UUID.randomUUID().toString())
            .toJobParameters();

    // 첫 번째 Job 실행 전 DB 데이터 확인
    Long initialCount = jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM contents
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'
        """,
        Long.class
    );

    log.info("[① 초기 상태] DB 저장 건수: {}", initialCount);
    assertEquals(0L, initialCount.longValue());

    // 실제 Job 실행
    JobExecution firstExecution =
        jobLauncherTestUtils.launchJob(parameters);

    // 첫 Job 실행이 실패했는지 확인
    assertEquals(BatchStatus.FAILED, firstExecution.getStatus());

    // 장애 직후 DB 저장 건수 확인
    Long failureCount = jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM contents
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'
        """,
        Long.class
    );

    log.info("[② 장애 발생] DB 저장 건수: {}", failureCount);
    assertEquals(6550L, failureCount);

    // 첫 실행 Job 안의 step을 꺼내서 체크포인트(page가 6인지, targetDate 저장됐는지) 확인
    StepExecution moviesStepExecution = firstExecution.getStepExecutions()
        .stream()
        .filter(step -> step.getStepName().equals("importTmdbMoviesStep"))
        .findFirst()
        .orElseThrow();

    ExecutionContext context = moviesStepExecution.getExecutionContext();

    assertEquals(328, context.getInt("tmdb.movies.page"));
    assertNotNull(context.getString("tmdb.movies.targetDate"));

    // 기존 데이터 실제 재처리 확인: 기존 10건의 title 임시 변경
    int updateRows = jdbcTemplate.update(
        """
        UPDATE contents
        SET title = 'REPROCESS_TEST'
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'
          AND external_id IN (
                '32800', '32801', '32802', '32803', '32804',
                '32805', '32806', '32807', '32808', '32809'
          )
        """
    );

    log.info("[③ 멱등성 검증] 재처리 대상 title 변경 건수: {}", updateRows);
    assertEquals(10, updateRows);

    // 328 페이지부터 재시작
    calledPages.clear();

    // Job 다시 실행
    JobExecution secondExecution =
        jobLauncherTestUtils.launchJob(parameters);

    assertEquals(BatchStatus.COMPLETED, secondExecution.getStatus());

    // 재시작이 실제 저장 page 부터 됐는지 확인
    assertEquals(328, calledPages.get(0));

    // title 복원 검증
    for (int i = 0; i < 10; i++) {

      String externalId = String.valueOf(32800 + i);

      String actualTitle = jdbcTemplate.queryForObject(
          """
          SELECT title
          FROM contents
          WHERE provider = 'tmdb'
            AND category = 'MOVIE'
            AND external_id = ?
          """,
          String.class,
          externalId
      );

      assertEquals("test-title-" + i, actualTitle);
    }

    log.info("[④ 멱등성 검증] 재처리 대상 10건의 title 복원 확인 완료");

    // 재시작 후 ID 비교
    Set<String> expectedIds = new HashSet<>();
    Set<String> actualIds = new HashSet<>();

    for (int page = 1; page <= 500; page++) {
      for (int i = 0; i < 20; i++) {
        expectedIds.add(String.valueOf(page * 100 + i));
      }
    }

    List<String> dbIds = jdbcTemplate.queryForList(
        """
        SELECT external_id
        FROM contents
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'
        """,
        String.class
    );

    actualIds.addAll(dbIds);

    log.info("[⑤ ID 검증] 예상 ID 건수: {}", expectedIds.size());
    log.info("[⑤ ID 검증] 실제 ID 건수: {}", actualIds.size());
    assertEquals(expectedIds, actualIds);

    // 실제 postgreSQL 에 저장된 영화 데이터 건수 확인
    Long savedCount = jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM contents
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'   
        """,
        Long.class
    );

    log.info("[⑥ 최종 건수] DB 저장 건수: {}", savedCount);
    assertEquals(10000L, savedCount);

    // 중복 행 0건 검증
    Long totalRowCount = jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM contents
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'   
        """,
        Long.class
    );

    Long distinctIdCount = jdbcTemplate.queryForObject(
        """
        SELECT COUNT(DISTINCT external_id)
        FROM contents
        WHERE provider = 'tmdb'
          AND category = 'MOVIE'
        """,
        Long.class
    );

    long duplicateRowCount = totalRowCount - distinctIdCount;

    assertEquals(0L, duplicateRowCount);

    // 로그
    log.info("========== TMDB 배치 검증 결과 ==========");
    log.info("테스트 시작 전 DB 건수: {}", initialCount);
    log.info("장애 직후 저장 건수: {}", failureCount);
    log.info("재처리 대상 title 변경 건수: {}", updateRows);
    log.info("재처리 대상 10건의 title 복원 확인 완료");
    log.info("예상 ID 건수: {}", expectedIds.size());
    log.info("실제 ID 건수: {}", actualIds.size());
    log.info("ID 일치 여부: {}", expectedIds.equals(actualIds));
    log.info("최종 저장 건수: {}", savedCount);
    log.info("중복 행 건수: {}", duplicateRowCount);
    log.info("=======================================");
  }
}
