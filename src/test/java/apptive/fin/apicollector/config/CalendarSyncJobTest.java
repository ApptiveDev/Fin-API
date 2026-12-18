package apptive.fin.apicollector.config;

import apptive.fin.apicollector.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class CalendarSyncJobTest extends IntegrationTestSupport {

    @Autowired
    private List<Job> jobs;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JobOperator jobOperator;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<String> ran = new CopyOnWriteArrayList<>();

    // 수집 워크플로(_collect.yml)가 SPRING_BATCH_JOB_NAME으로 이 이름들을 넘긴다.
    @Test
    void jobNamesMatchCollectWorkflow() {
        assertThat(jobs).extracting(Job::getName)
                .containsExactlyInAnyOrder("financialProductSyncJob", "calendarSyncJob");
    }

    @Test
    void runsPolicyProductRoundsBeforeYouthPolicies() throws Exception {
        Job job = new CalendarSyncJobConfig().calendarSyncJob(
                jobRepository,
                recording("syncPolicyProductRoundStep"),
                recording("syncYouthPolicyStep")
        );

        JobExecution execution = jobOperator.start(
                job, new JobParametersBuilder().addLong("run", System.nanoTime()).toJobParameters());

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(ran).containsExactly("syncPolicyProductRoundStep", "syncYouthPolicyStep");
    }

    private Step recording(String name) {
        return new StepBuilder(name, jobRepository)
                .tasklet((contribution, context) -> {
                    ran.add(name);
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }
}
