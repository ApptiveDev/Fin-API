package apptive.fin.apicollector.product.service;

import apptive.fin.apicollector.Source;
import apptive.fin.apicollector.normalize.dto.ProductDraft;
import apptive.fin.apicollector.normalize.dto.ProductPropertyDraft;
import apptive.fin.apicollector.product.ProductType;
import apptive.fin.apicollector.raw.ProductRaw;
import apptive.fin.apicollector.raw.ProductRawRepository;
import apptive.fin.apicollector.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProductSyncServiceIntegrationTest extends IntegrationTestSupport {

    private static final int NORMALIZER_VERSION = 7;

    @Autowired
    private ProductSyncService productSyncService;

    @Autowired
    private ProductRawRepository productRawRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        // product 삭제 시 product_properties는 CASCADE. product_source는 Flyway 시드 유지.
        jdbcTemplate.update("DELETE FROM product");
        jdbcTemplate.update("DELETE FROM provider");
        jdbcTemplate.update("DELETE FROM product_raw");
    }

    @Test
    void createsProductProviderAndPropertyAndMarksRawNormalized() {
        long rawId = saveRaw(Source.FSS, "FSS-1");

        productSyncService.sync(List.of(draft(rawId, Source.FSS, "FSS-1", "첫적금", "테스트은행", "https://bank.example/a")));

        assertThat(jdbcTemplate.queryForMap("SELECT product_name, original_name, content FROM product WHERE product_code = 'FSS-1'"))
                .containsEntry("product_name", "첫적금")
                .containsEntry("original_name", "첫적금")
                .containsEntry("content", "첫적금 설명");
        assertThat(jdbcTemplate.queryForMap("SELECT name, apply_url FROM provider WHERE code = 'P1'"))
                .containsEntry("name", "테스트은행")
                .containsEntry("apply_url", "https://bank.example");
        assertThat(property("FSS-1"))
                .containsEntry("apply_url", "https://bank.example/a")
                .containsEntry("is_joinable", true);
        assertThat(rawNormalizerVersion(rawId)).isEqualTo(NORMALIZER_VERSION);
    }

    @Test
    void updatesExistingProductAndProviderInsteadOfAddingRows() {
        long rawId = saveRaw(Source.FSS, "FSS-1");
        productSyncService.sync(List.of(draft(rawId, Source.FSS, "FSS-1", "첫적금", "테스트은행", "https://bank.example/a")));

        productSyncService.sync(List.of(draft(rawId, Source.FSS, "FSS-1", "바뀐적금", "바뀐은행", "https://bank.example/a")));

        assertThat(count("product")).isEqualTo(1);
        assertThat(count("provider")).isEqualTo(1);
        assertThat(count("product_properties")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT product_name FROM product", String.class)).isEqualTo("바뀐적금");
        assertThat(jdbcTemplate.queryForObject("SELECT name FROM provider", String.class)).isEqualTo("바뀐은행");
    }

    // FSS·KFB 신청 링크는 BankProductUrlTasklet이 검증해 덮어쓰므로, 재정규화가 그 값을 되돌리면 안 된다.
    @ParameterizedTest
    @CsvSource({
            "FSS,    https://bank.example/verified",
            "KFB,    https://bank.example/verified",
            "ONTONG, https://bank.example/new",
    })
    void keepsVerifiedApplyUrlOnResyncOnlyForBankSources(Source source, String expectedApplyUrl) {
        long rawId = saveRaw(source, "P-1");
        productSyncService.sync(List.of(draft(rawId, source, "P-1", "상품", "테스트은행", "https://bank.example/old")));
        jdbcTemplate.update("UPDATE product_properties SET apply_url = 'https://bank.example/verified'");

        productSyncService.sync(List.of(draft(rawId, source, "P-1", "상품", "테스트은행", "https://bank.example/new")));

        assertThat(property("P-1")).containsEntry("apply_url", expectedApplyUrl);
    }

    @Test
    void onlyMarksRawNormalizedWhenDraftIsNotSaved() {
        long rawId = saveRaw(Source.ONTONG, "ONT-1");
        ProductDraft notSaved = draft(rawId, Source.ONTONG, "ONT-1", "정책", "기관", null).toBuilder()
                .saveProduct(false)
                .build();

        productSyncService.sync(List.of(notSaved));

        assertThat(count("product")).isZero();
        assertThat(count("provider")).isZero();
        assertThat(rawNormalizerVersion(rawId)).isEqualTo(NORMALIZER_VERSION);
    }

    @Test
    void disablesOnlyProductsOfSourceWhoseRawWasNotSeenSinceCutoff() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(1));
        syncWithRaw(Source.FSS, "FSS-SEEN");
        syncWithRaw(Source.FSS, "FSS-UNSEEN");
        syncWithRaw(Source.ONTONG, "ONT-UNSEEN");
        markRawLastSeen("FSS-UNSEEN", cutoff.minus(Duration.ofDays(1)));
        markRawLastSeen("ONT-UNSEEN", cutoff.minus(Duration.ofDays(1)));

        int disabled = productSyncService.disableAllUnseenProducts(Source.FSS, cutoff);

        assertThat(disabled).isEqualTo(1);
        assertThat(property("FSS-SEEN")).containsEntry("is_joinable", true);
        assertThat(property("FSS-UNSEEN")).containsEntry("is_joinable", false);
        assertThat(property("ONT-UNSEEN")).containsEntry("is_joinable", true);
    }

    private long saveRaw(Source source, String externalId) {
        return productRawRepository.save(new ProductRaw(source, externalId, "hash", "{}", ProductType.SAVING)).getId();
    }

    private void syncWithRaw(Source source, String productCode) {
        long rawId = saveRaw(source, productCode);
        productSyncService.sync(List.of(draft(rawId, source, productCode, productCode, "테스트은행", null)));
    }

    // disableBySourceAndLastSeenBefore는 product_code와 raw의 external_id를 이어 붙인다.
    private void markRawLastSeen(String externalId, Instant lastSeen) {
        jdbcTemplate.update("UPDATE product_raw SET last_seen_at = ? WHERE external_id = ?",
                Timestamp.from(lastSeen), externalId);
    }

    private static ProductDraft draft(
            long rawId,
            Source source,
            String productCode,
            String productName,
            String providerName,
            String applyUrl
    ) {
        return ProductDraft.builder()
                .rawId(rawId)
                .rawSource(source)
                .normalizerVersion(NORMALIZER_VERSION)
                .sourceCode(source.name())
                .type(ProductType.SAVING)
                .productCode(productCode)
                .productName(productName)
                .content(productName + " 설명")
                .properties(List.of(ProductPropertyDraft.builder()
                        .providerCode("P1")
                        .providerName(providerName)
                        .providerApplyUrl("https://bank.example")
                        .intrRateType("S")
                        .reserveType("F")
                        .saveTerm(12)
                        .baseRate(new BigDecimal("2.00"))
                        .maxRate(new BigDecimal("3.00"))
                        .applyUrl(applyUrl)
                        .build()))
                .build();
    }

    private Map<String, Object> property(String productCode) {
        return jdbcTemplate.queryForMap("""
                SELECT pp.apply_url, pp.is_joinable
                  FROM product_properties pp
                  JOIN product p ON p.id = pp.product_id
                 WHERE p.product_code = ?
                """, productCode);
    }

    private Integer rawNormalizerVersion(long rawId) {
        return jdbcTemplate.queryForObject(
                "SELECT normalizer_version FROM product_raw WHERE id = ? AND normalized_at IS NOT NULL",
                Integer.class, rawId);
    }

    private int count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
