package io.github.softcatch.marketleaders;

import static com.tngtech.archunit.base.DescribedPredicate.alwaysTrue;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Arrays;

/** 실제 코드의 모듈 경계 검사. 규칙이 위반을 잡는지는 {@link ModuleBoundaryRuleTest}가 확인한다. */
@AnalyzeClasses(packagesOf = MarketLeadersApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundaryTest {

    // *는 marketleaders 자리다. 예제 클래스(violation, allowed)에도 같은 규칙을 쓰려고 열어 둔다.
    private static final String ROOT = "io.github.softcatch.*.";
    private static final String COMMON = ROOT + "common..";
    private static final String COLLECTOR_INFRA = ROOT + "collector.infra..";

    @ArchTest
    static final ArchRule domain은_다른_계층을_모른다 = layerMustNotDependOn("domain", "api", "application", "infra");

    @ArchTest
    static final ArchRule application은_api와_infra를_모른다 = layerMustNotDependOn("application", "api", "infra");

    @ArchTest
    static final ArchRule api는_infra를_모른다 = layerMustNotDependOn("api", "infra");

    @ArchTest
    static final ArchRule infra는_api와_application을_모른다 = layerMustNotDependOn("infra", "api", "application");

    @ArchTest
    static final ArchRule 다른_기능은_application만_쓴다 = slices().matching(ROOT + "(*)..")
            .should().notDependOnEachOther()
            .ignoreDependency(alwaysTrue(), resideInAnyPackage(ROOT + "*.application..", COMMON))
            .because("다른 기능은 그 기능의 application만 호출한다")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule common은_기능을_모른다 = noClasses().that().resideInAPackage(COMMON)
            .should().dependOnClassesThat(resideInAPackage(ROOT + "*..").and(not(resideInAPackage(COMMON))))
            .because("common은 모든 기능이 쓰므로 기능에 의존하면 순환한다")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule collector_infra는_밖으로_나가지_않는다 = noClasses().that().resideOutsideOfPackage(COLLECTOR_INFRA)
            .should().dependOnClassesThat().resideInAPackage(COLLECTOR_INFRA)
            .because("외부 API 응답 형식이 밖으로 나가면 데이터 출처를 바꿀 때 나머지도 바뀐다");

    @ArchTest
    static final ArchRule domain은_Spring을_모른다 = noClasses().that().resideInAPackage(ROOT + "*.domain..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework..")
            .because("domain의 계산은 Spring 없이 테스트한다")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule 기능의_클래스는_네_계층_안에만_둔다 = classes().that().resideInAPackage(ROOT + "*..")
            .and().resideOutsideOfPackage(COMMON)
            .should().resideInAnyPackage(
                    ROOT + "*.api..", ROOT + "*.application..", ROOT + "*.domain..", ROOT + "*.infra..")
            .because("네 계층 밖의 클래스는 계층 규칙이 검사하지 못한다")
            .allowEmptyShould(true);

    private static ArchRule layerMustNotDependOn(String layer, String... forbidden) {
        String[] targets = Arrays.stream(forbidden).map(name -> ROOT + "*." + name + "..").toArray(String[]::new);
        return noClasses().that().resideInAPackage(ROOT + "*." + layer + "..")
                .should().dependOnClassesThat(resideInAnyPackage(targets).and(not(resideInAPackage(COMMON))))
                .because("의존 방향은 api → application → domain이고 infra는 domain의 인터페이스를 구현한다")
                .allowEmptyShould(true);
    }
}
