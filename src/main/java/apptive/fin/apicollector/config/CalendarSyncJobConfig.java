package apptive.fin.apicollector.config;

import apptive.fin.apicollector.tasklet.SyncPolicyProductRoundTasklet;
import apptive.fin.apicollector.tasklet.SyncYouthPolicyTasklet;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * B1 캘린더(정책상품 회차, 온통청년 청년정책) 잡. 하루 1회 이상 갱신해야 해서 2주 간격 상품 수집 잡과 나눴다.
 * 정책상품 회차는 상품 테이블의 상품에 붙으므로, 상품 수집 뒤에 돌려야 새 정책상품의 회차까지 채워진다
 * (수집 워크플로가 상품 잡 다음에 이 잡을 돌린다).
 */
@Configuration
public class CalendarSyncJobConfig {

    // 정책상품 회차는 로컬 파일이라 외부 호출인 온통청년보다 먼저 둔다.
    @Bean
    public Job calendarSyncJob(
            JobRepository jobRepository,
            Step syncPolicyProductRoundStep,
            Step syncYouthPolicyStep
    ) {
        return new JobBuilder("calendarSyncJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .start(syncPolicyProductRoundStep)
                .next(syncYouthPolicyStep)
                .build();
    }

    @Bean
    public Step syncPolicyProductRoundStep(
            JobRepository jobRepository,
            PlatformTransactionManager transactionManager,
            SyncPolicyProductRoundTasklet syncPolicyProductRoundTasklet
    ) {
        return new StepBuilder(SyncPolicyProductRoundTasklet.STEP_NAME, jobRepository)
                .tasklet(syncPolicyProductRoundTasklet, transactionManager)
                .build();
    }

    // 정책 목록 조회와 저장을 한 트랜잭션에 묶지 않는다. 저장은 YouthPolicySyncService가 트랜잭션을 연다.
    @Bean
    public Step syncYouthPolicyStep(
            JobRepository jobRepository,
            SyncYouthPolicyTasklet syncYouthPolicyTasklet
    ) {
        return new StepBuilder(SyncYouthPolicyTasklet.STEP_NAME, jobRepository)
                .tasklet(syncYouthPolicyTasklet, new ResourcelessTransactionManager())
                .build();
    }
}
