package io.github.softcatch.marketleaders;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * {@link ModuleBoundaryTest}의 규칙이 일부러 어긴 클래스를 잡고, 허용할 의존은 막지 않는지 확인한다.
 * 예제 클래스는 marketleaders 패키지 밖에 있어 실제 코드 검사와 컴포넌트 스캔에 섞이지 않는다.
 */
class ModuleBoundaryRuleTest {

    private static final JavaClasses VIOLATIONS = new ClassFileImporter().importPackages("io.github.softcatch.violation");
    private static final JavaClasses ALLOWED = new ClassFileImporter().importPackages("io.github.softcatch.allowed");

    @Test
    void domain이_다른_계층을_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.domain은_다른_계층을_모른다,
                "PriceDomain.api", "PriceDomain.application", "PriceDomain.infra");
    }

    @Test
    void application이_api나_infra를_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.application은_api와_infra를_모른다,
                "PriceApplication.api", "PriceApplication.infra", "CollectorApplication.infra");
    }

    @Test
    void api가_infra를_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.api는_infra를_모른다,
                "PriceApi.infra", "StockApi.priceInfra", "StockApi.collectorInfra");
    }

    @Test
    void infra가_api나_application을_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.infra는_api와_application을_모른다,
                "PriceInfra.api", "PriceInfra.application");
    }

    @Test
    void 다른_기능의_application이_아닌_곳을_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.다른_기능은_application만_쓴다,
                "StockApi.priceApi", "StockApi.priceDomain", "StockApi.priceInfra", "StockApi.collectorInfra");
    }

    @Test
    void common이_기능을_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.common은_기능을_모른다, "CommonConfig.priceApplication");
    }

    @Test
    void collector_infra를_밖에서_쓰면_같은_기능이어도_잡는다() {
        assertViolations(ModuleBoundaryTest.collector_infra는_밖으로_나가지_않는다,
                "CollectorApplication.infra", "StockApi.collectorInfra");
    }

    @Test
    void domain이_Spring을_쓰면_잡는다() {
        assertViolations(ModuleBoundaryTest.domain은_Spring을_모른다, "PriceDomain");
    }

    @Test
    void 기능의_클래스가_네_계층_밖에_있으면_잡는다() {
        assertViolations(ModuleBoundaryTest.기능의_클래스는_네_계층_안에만_둔다, "PriceService");
    }

    /** 어긴 곳(클래스.필드)이 빠짐없이, 그것만 잡혔는지 보고, 같은 규칙이 허용할 의존은 통과시키는지 본다. */
    private static void assertViolations(ArchRule rule, String... expected) {
        String report = String.join("\n", rule.evaluate(VIOLATIONS).getFailureReport().getDetails());
        List<String> origins = Pattern.compile("(?:Field|Class) <[a-z.]*([\\w.]+)>").matcher(report)
                .results().map(match -> match.group(1)).toList();
        assertThat(origins).as(report).containsExactlyInAnyOrder(expected);

        assertThat(ALLOWED).isNotEmpty();
        rule.check(ALLOWED);
    }
}
