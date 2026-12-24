package apptive.fin.apicollector.client.fss;

import apptive.fin.apicollector.config.CollectorProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class FssClientTest {

    private static final String DEPOSIT = "http://localhost/finlifeapi/depositProductsSearch.json?auth=KEY&topFinGrpNo=020000&pageNo=";
    private static final String SAVING = "http://localhost/finlifeapi/savingProductsSearch.json?auth=KEY&topFinGrpNo=020000&pageNo=";
    private static final String EMPTY_PAGE = """
            {"result": {"baseList": [], "optionList": []}}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost");
    // 예금·적금 경로를 Map.of로 돌아 요청 순서가 정해져 있지 않다.
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
    private final FssClient client = new FssClient(
            properties(2), builder.build(), objectMapper, new FssOptionOrdering(objectMapper));

    @Test
    void attachesOnlyMatchingOptionsToEachProductAndWrapsSourceInfo() {
        expect(DEPOSIT + 1, """
                {"result": {
                  "baseList": [{"dcls_month": "202612", "fin_co_no": "0010001", "fin_prdt_cd": "D-1", "fin_prdt_nm": "예금"}],
                  "optionList": [
                    {"dcls_month": "202612", "fin_co_no": "0010001", "fin_prdt_cd": "D-1", "save_trm": "12"},
                    {"dcls_month": "202612", "fin_co_no": "0010001", "fin_prdt_cd": "OTHER", "save_trm": "6"}
                  ]
                }}
                """);
        expect(SAVING + 1, EMPTY_PAGE);

        List<FssRawProduct> products = client.fetchAll();

        server.verify();
        assertThat(products).singleElement().satisfies(product -> {
            assertThat(product.productType()).isEqualTo(FssProductType.DEPOSIT);
            assertThat(product.externalId()).isEqualTo("FSS:DEPOSIT:020000:0010001:D-1");
            JsonNode raw = product.raw();
            assertThat(raw.path("source").asString()).isEqualTo("FSS");
            assertThat(raw.path("productType").asString()).isEqualTo("DEPOSIT");
            assertThat(raw.path("financialGroupCode").asString()).isEqualTo("020000");
            assertThat(raw.path("financialGroupName").asString()).isEqualTo("은행");
            assertThat(raw.path("base").path("fin_prdt_nm").asString()).isEqualTo("예금");
            assertThat(raw.path("options")).hasSize(1);
            assertThat(raw.path("options").get(0).path("fin_prdt_cd").asString()).isEqualTo("D-1");
        });
    }

    @Test
    void omitsCompanyCodeFromExternalIdWhenMissingAndSkipsProductsWithoutProductCode() {
        expect(DEPOSIT + 1, EMPTY_PAGE);
        expect(SAVING + 1, """
                {"result": {
                  "baseList": [
                    {"dcls_month": "202612", "fin_prdt_cd": "S-1"},
                    {"dcls_month": "202612", "fin_co_no": "0010001", "fin_prdt_cd": " "}
                  ]
                }}
                """);

        List<FssRawProduct> products = client.fetchAll();

        assertThat(products)
                .extracting(FssRawProduct::externalId)
                .containsExactly("FSS:SAVING:020000:S-1");
        assertThat(products.get(0).raw().path("options")).isEmpty();
    }

    @Test
    void requestsNextPageOnlyWhileThePageIsFull() {
        // pageSize 2: 가득 찬 페이지 다음에는 요청을 이어 가고, 덜 찬 페이지나 빈 페이지에서 멈춘다.
        expect(DEPOSIT + 1, page("D-1", "D-2"));
        expect(DEPOSIT + 2, page("D-3"));
        expect(SAVING + 1, page("S-1", "S-2"));
        expect(SAVING + 2, EMPTY_PAGE);

        List<FssRawProduct> products = client.fetchAll();

        server.verify();
        assertThat(products)
                .extracting(product -> product.raw().path("base").path("fin_prdt_cd").asString())
                .containsExactlyInAnyOrder("D-1", "D-2", "D-3", "S-1", "S-2");
    }

    @Test
    void treatsResponseWithoutBaseListAsEmptyPage() {
        expect(DEPOSIT + 1, """
                {"result": {"err_cd": "010", "err_msg": "인증키가 유효하지 않습니다."}}
                """);
        expect(SAVING + 1, "{}");

        List<FssRawProduct> products = client.fetchAll();

        server.verify();
        assertThat(products).isEmpty();
    }

    private void expect(String url, String json) {
        server.expect(requestTo(url))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private static String page(String... productCodes) {
        StringBuilder bases = new StringBuilder();
        for (String code : productCodes) {
            if (!bases.isEmpty()) {
                bases.append(',');
            }
            bases.append("{\"dcls_month\": \"202612\", \"fin_co_no\": \"0010001\", \"fin_prdt_cd\": \"%s\"}".formatted(code));
        }
        return "{\"result\": {\"baseList\": [" + bases + "], \"optionList\": []}}";
    }

    private static CollectorProperties properties(int pageSize) {
        return new CollectorProperties(
                true, null, null, 1, 100, 1,
                null,
                new CollectorProperties.Fss("http://localhost", "KEY", pageSize),
                null
        );
    }
}
