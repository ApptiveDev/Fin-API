package apptive.fin.apicollector.product.service;

import apptive.fin.apicollector.product.service.PreferentialRateAuditService.Result;
import apptive.fin.apicollector.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PreferentialRateAuditIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private PreferentialRateAuditService auditService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long sourceId;
    private long providerId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM product");
        jdbcTemplate.update("DELETE FROM provider");
        sourceId = jdbcTemplate.queryForObject("SELECT id FROM product_source WHERE code = 'FSS'", Long.class);
        providerId = jdbcTemplate.queryForObject(
                "INSERT INTO provider (source_id, code, name) VALUES (?, 'P1', '테스트은행') RETURNING id", Long.class, sourceId);
    }

    @Test
    void countsOptionsByComparingRateSumWithPublishedGap() {
        rate(option("MATCH", "SAVING", true, "4.00"), "BANK_CARD_USAGE", "1.00");
        option("NO_GAP", "SAVING", true, "3.00");
        rate(option("UNDER", "SAVING", true, "4.00"), "BANK_CARD_USAGE", "0.50");
        rate(option("OVER", "DEPOSIT", true, "4.00"), "BANK_CARD_USAGE", "1.50");
        option("NO_RATES", "SAVING", true, "4.00");
        // 가입 불가 옵션과 잔액 구간 금리가 섞이는 파킹통장은 세지 않는다.
        option("INACTIVE", "SAVING", false, "4.00");
        option("PARKING", "PARKING", true, "4.00");

        assertThat(auditService.audit()).isEqualTo(Map.of(
                Result.MATCH, 2, Result.SUM_UNDER, 1, Result.SUM_OVER, 1, Result.NO_RATES, 1));
    }

    @Test
    void countsOnlyHighestAgeBracket() {
        long option = option("AGE", "SAVING", true, "3.30");
        rate(option, "BANK_AGE", "0.10");
        rate(option, "BANK_AGE", "0.30");

        assertThat(auditService.audit()).isEqualTo(Map.of(Result.MATCH, 1));
    }

    private long option(String code, String type, boolean joinable, String maxRate) {
        Long productId = jdbcTemplate.queryForObject(
                "INSERT INTO product (source_id, type, product_code, product_name, original_name) VALUES (?, ?, ?, ?, ?) RETURNING id",
                Long.class, sourceId, type, code, code, code);
        return jdbcTemplate.queryForObject(
                "INSERT INTO product_properties (product_id, provider_id, is_joinable, save_trm, base_rate, max_rate)"
                        + " VALUES (?, ?, ?, 12, 3.00, ?::numeric) RETURNING id",
                Long.class, productId, providerId, joinable, maxRate);
    }

    private void rate(long propertyId, String keyword, String rate) {
        jdbcTemplate.update(
                "INSERT INTO product_preferential_rates (product_property_id, keyword_code, rate, description) VALUES (?, ?, ?::numeric, '조건')",
                propertyId, keyword, rate);
    }
}
