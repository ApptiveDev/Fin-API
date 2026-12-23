package apptive.fin.apicollector.tasklet;

import apptive.fin.apicollector.product.service.PreferentialRateAuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.stereotype.Component;

/** 정규화가 끝난 예적금의 우대금리가 공시 최고금리와 맞는지 집계해 로그로 남긴다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditPreferentialRateTasklet implements Tasklet {

    private final PreferentialRateAuditService preferentialRateAuditService;

    @Override
    public RepeatStatus execute(
            StepContribution contribution,
            ChunkContext chunkContext
    ) {
        log.info("AuditPreferentialRateTasklet: {}", preferentialRateAuditService.audit());
        return RepeatStatus.FINISHED;
    }
}
