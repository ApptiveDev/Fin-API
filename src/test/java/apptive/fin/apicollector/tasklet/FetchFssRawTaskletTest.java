package apptive.fin.apicollector.tasklet;

import apptive.fin.apicollector.Mode;
import apptive.fin.apicollector.Source;
import apptive.fin.apicollector.client.fss.FssClient;
import apptive.fin.apicollector.client.fss.FssFinancialGroup;
import apptive.fin.apicollector.client.fss.FssProductType;
import apptive.fin.apicollector.client.fss.FssRawProduct;
import apptive.fin.apicollector.config.CollectorProperties;
import apptive.fin.apicollector.product.ProductType;
import apptive.fin.apicollector.raw.RawProductSaveService;
import apptive.fin.apicollector.raw.SaveResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.NullNode;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class FetchFssRawTaskletTest {

    private final FssClient fssClient = mock(FssClient.class);
    private final RawProductSaveService saveService = mock(RawProductSaveService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void savesEachProductAsFssRawWithMatchingProductType() {
        JsonNode depositRaw = objectMapper.createObjectNode().put("name", "예금");
        JsonNode savingRaw = objectMapper.createObjectNode().put("name", "적금");
        when(fssClient.fetchAll()).thenReturn(List.of(
                product(FssProductType.DEPOSIT, "FSS:DEPOSIT:020000:0010001:D-1", depositRaw),
                product(FssProductType.SAVING, "FSS:SAVING:020000:0010001:S-1", savingRaw)
        ));
        when(saveService.saveOrUpdate(any(), anyString(), any(), any())).thenReturn(SaveResult.INSERTED);

        tasklet(Mode.SYNC).execute(null, null);

        verify(saveService).saveOrUpdate(Source.FSS, "FSS:DEPOSIT:020000:0010001:D-1", depositRaw, ProductType.DEPOSIT);
        verify(saveService).saveOrUpdate(Source.FSS, "FSS:SAVING:020000:0010001:S-1", savingRaw, ProductType.SAVING);
    }

    @Test
    void skipsInvalidProductsAndSavesTheRest() {
        JsonNode raw = objectMapper.createObjectNode();
        when(fssClient.fetchAll()).thenReturn(List.of(
                new FssRawProduct(FssProductType.DEPOSIT, null, "FSS:NO-GROUP", raw),
                product(FssProductType.DEPOSIT, null, raw),
                product(FssProductType.DEPOSIT, " ", raw),
                product(FssProductType.DEPOSIT, "FSS:NULL-RAW", null),
                product(FssProductType.DEPOSIT, "FSS:MISSING-RAW", MissingNode.getInstance()),
                product(FssProductType.DEPOSIT, "FSS:JSON-NULL-RAW", NullNode.getInstance()),
                product(FssProductType.DEPOSIT, "FSS:VALID", raw)
        ));
        when(saveService.saveOrUpdate(any(), anyString(), any(), any())).thenReturn(SaveResult.UNCHANGED);

        tasklet(Mode.SYNC).execute(null, null);

        verify(saveService).saveOrUpdate(eq(Source.FSS), eq("FSS:VALID"), eq(raw), eq(ProductType.DEPOSIT));
        verifyNoMoreInteractions(saveService);
    }

    @Test
    void skipsFetchInNormalizeOnlyMode() {
        tasklet(Mode.NORMALIZE_ONLY).execute(null, null);

        verifyNoInteractions(fssClient, saveService);
    }

    private FetchFssRawTasklet tasklet(Mode mode) {
        return new FetchFssRawTasklet(fssClient, saveService, properties(mode));
    }

    private static FssRawProduct product(FssProductType type, String externalId, JsonNode raw) {
        return new FssRawProduct(type, FssFinancialGroup.BANK, externalId, raw);
    }

    private static CollectorProperties properties(Mode mode) {
        return new CollectorProperties(true, Source.FSS, mode, 1, 100, 1, null, null, null);
    }
}
