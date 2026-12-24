package apptive.fin.apicollector.product.service;

import apptive.fin.apicollector.product.KeywordValueEnum;
import apptive.fin.apicollector.product.ProductType;
import apptive.fin.apicollector.product.entity.Product;
import apptive.fin.apicollector.product.entity.ProductPreferentialRate;
import apptive.fin.apicollector.product.entity.ProductProperty;
import apptive.fin.apicollector.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

/**
 * 가입 가능한 예적금 옵션마다 저장된 우대금리 합과 공시 금리 차이(최고금리 - 기본금리)를 비교한다.
 * 추출 누락·과다를 찾기 위한 점검이라 값을 고치지 않고 기록만 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PreferentialRateAuditService {

    public enum Result {
        MATCH,
        // 우대 합이 더 작다: 조건 누락, 또는 원문에 없는 이벤트 금리
        SUM_UNDER,
        // 우대 합이 더 크다: 택일 조건, 합산 한도, 기간 구분 누락
        SUM_OVER,
        // 최고금리가 더 높은데 우대가 하나도 없다: 원문에 조건별 금리가 없는 상품도 여기에 들어간다
        NO_RATES
    }

    private final ProductRepository productRepository;

    @Transactional(readOnly = true)
    public Map<Result, Integer> audit() {
        Map<Result, Integer> counts = new EnumMap<>(Result.class);
        for (Product product : productRepository.findAllWithJoinableProperty()) {
            if (product.getType() != ProductType.DEPOSIT && product.getType() != ProductType.SAVING) {
                continue;
            }
            for (ProductProperty property : product.getProperties()) {
                if (!Boolean.TRUE.equals(property.getIsJoinable())
                        || property.getBaseRate() == null || property.getMaxRate() == null) {
                    continue;
                }
                BigDecimal gap = property.getMaxRate().subtract(property.getBaseRate());
                BigDecimal sum = preferentialRateSum(property);
                Result result = compare(gap, sum);
                counts.merge(result, 1, Integer::sum);
                if (result != Result.MATCH) {
                    log.warn("Preferential rate mismatch. result={}, productCode={}, productName={}, saveTrm={}, gap={}, sum={}",
                            result, product.getProductCode(), product.getProductName(), property.getSaveTrm(), gap, sum);
                }
            }
        }
        return counts;
    }

    private Result compare(BigDecimal gap, BigDecimal sum) {
        int compared = sum.compareTo(gap);
        if (compared == 0) {
            return Result.MATCH;
        }
        if (sum.signum() == 0) {
            return Result.NO_RATES;
        }
        return compared < 0 ? Result.SUM_UNDER : Result.SUM_OVER;
    }

    // 나이 우대는 한 사람이 한 구간에만 해당하므로 가장 높은 구간 하나만 더한다.
    private BigDecimal preferentialRateSum(ProductProperty property) {
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal highestAgeRate = BigDecimal.ZERO;
        for (ProductPreferentialRate rate : property.getPreferentialRates()) {
            if (rate.getKeywordCode() == KeywordValueEnum.BANK_AGE) {
                highestAgeRate = highestAgeRate.max(rate.getRate());
            }
            else {
                sum = sum.add(rate.getRate());
            }
        }
        return sum.add(highestAgeRate);
    }
}
