
package pu.fmi.modelrent.homework.hw3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.BIG_DECIMAL;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import pu.fmi.modelrent.external.BillingService;
import pu.fmi.modelrent.external.NotificationService;
import pu.fmi.modelrent.external.PaymentDeclinedException;
import pu.fmi.modelrent.model.Client;
import pu.fmi.modelrent.web.dto.SubmitJobRequest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Домашна работа 3: Дневникът на дежурния.
 *
 * <p>Всички тестове от домашното се пишат в този клас. Пример за един ден: {@link ExampleDayIT}.
 *
 * <p>Готовата част (анотациите, полетата и четирите метода за банката и имейла) не се променя.
 * Тестовете и помощните методи за контролните точки ги пишете вие.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class DaysInModelRentIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JsonMapper jsonMapper;

    // ==================== Готовата част: банката и имейлът ====================

    // Истинската банка бави 1,5 s и понякога отказва плащането, а истинският имейл бави 2 s.
    // Затова в теста те са заменени с mock-ове (Mockito, като в лекция 3). @MockitoBean казва на
    // Spring да сложи mock-а навсякъде в приложението вместо истинския клас.
    // По подразбиране mock-ът не прави нищо: всяко плащане минава и всеки имейл „тръгва“ веднага.

    @MockitoBean
    private BillingService billingService;

    @MockitoBean
    private NotificationService notificationService;

    /** Банката спира да работи: от този момент всяко плащане е отказано. */
    private void bankGoesDown() {
        doThrow(new PaymentDeclinedException("Bank is down"))
                .when(billingService).charge(any(Client.class), any(BigDecimal.class));
    }

    /** Банката отново работи: от този момент всяко плащане минава. */
    private void bankComesBack() {
        doNothing().when(billingService).charge(any(Client.class), any(BigDecimal.class));
    }

    /** Имейл сървърът спира да работи: от този момент всяко изпращане хвърля изключение. */
    private void emailGoesDown() {
        doThrow(new RuntimeException("SMTP is down"))
                .when(notificationService).send(any(Client.class), any(String.class));
    }

    /** Имейлът отново работи. */
    private void emailComesBack() {
        doNothing().when(notificationService).send(any(Client.class), any(String.class));
    }

    // ==================== Ден 1. Сутринта ====================

    // Тест morning()

    @Test
    void morning() throws Exception {

        // 08:00 Ана подава задача за 120 000 токена
        // на maritsa-small-1 и я стартира
        MvcTestResult response = submit("ana", "maritsa-small-1", 120_000);

        assertThat(response)
                .hasStatus(201)
                .bodyJson()
                .extractingPath("$.price")
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("6.00");

        Integer anaJob = id(response);

        assertThat(mvc.post().uri("/api/jobs/{id}/start", anaJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("RUNNING");

        // 08:30 Борис подава задача за 200 000 токена
        // на trakia-medium-1 и я стартира
        response = submit("boris", "trakia-medium-1", 200_000);

        assertThat(response)
                .hasStatus(201)
                .bodyJson()
                .extractingPath("$.price")
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("56.00");

        Integer borisJob = id(response);

        assertThat(mvc.post().uri("/api/jobs/{id}/start", borisJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("RUNNING");

        // 08:45 Вера подава задача за 50 000 токена
        // на trakia-medium-1 и се опитва да я стартира
        response = submit("vera", "trakia-medium-1", 50_000);

        assertThat(response)
                .hasStatus(201)
                .bodyJson()
                .extractingPath("$.price")
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("16.00");

        Integer veraJob = id(response);

        // В1: Системата приема задачата на Вера (201),
        // но отказва стартирането (409 "Model is busy"),
        // защото моделът вече се използва от Борис.
        // След неуспешния опит задачата остава QUEUED.
        assertThat(mvc.post().uri("/api/jobs/{id}/start", veraJob))
                .hasStatus(409)
                .bodyJson()
                .extractingPath("$.error")
                .isEqualTo("Model is busy");

        // 09:00 Контролна точка - проверяваме цялото табло

        // Проверяваме ТОЧНО кои модели са заети
        MvcTestResult modelsResponse =
                mvc.get().uri("/api/models").exchange();

        assertThat(modelsResponse).hasStatus(200);

        List<String> busyModels = JsonPath.read(
                modelsResponse.getResponse().getContentAsString(),
                "$[?(@.busy == true)].name"
        );

        assertThat(busyModels)
                .containsExactlyInAnyOrder(
                        "maritsa-small-1",
                        "trakia-medium-1"
                );

        // Проверяваме, че има точно три задачи
        MvcTestResult jobsResponse =
                mvc.get().uri("/api/jobs").exchange();

        assertThat(jobsResponse)
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .hasSize(3);

        // Проверяваме състоянието на ВСЯКА задача
        List<String> anaStatuses = JsonPath.read(
                jobsResponse.getResponse().getContentAsString(),
                "$[?(@.id == " + anaJob + ")].status"
        );

        assertThat(anaStatuses)
                .containsExactly("RUNNING");

        List<String> borisStatuses = JsonPath.read(
                jobsResponse.getResponse().getContentAsString(),
                "$[?(@.id == " + borisJob + ")].status"
        );

        assertThat(borisStatuses)
                .containsExactly("RUNNING");

        // В1: Проверката на таблото потвърждава,
        // че задачата на Вера остава QUEUED.
        List<String> veraStatuses = JsonPath.read(
                jobsResponse.getResponse().getContentAsString(),
                "$[?(@.id == " + veraJob + ")].status"
        );

        assertThat(veraStatuses)
                .containsExactly("QUEUED");
    }

    // Отговорът на В1 се пише при събитието в 08:45, например: // В1: ...

    // Помощен метод: подаване на задача през API
    private MvcTestResult submit(String client, String model, long tokens) {
        SubmitJobRequest request = new SubmitJobRequest(client, model, tokens);

        return mvc.post().uri("/api/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(request))
                .exchange();
    }

    // Помощен метод: вземаме ID от отговора на системата
    private Integer id(MvcTestResult response) throws Exception {
        return JsonPath.read(
                response.getResponse().getContentAsString(),
                "$.id"
        );
    }

    // ==================== Ден 2. Банката пада ====================

    // Тест bankIsDown()

    @Test
    void bankIsDown() throws Exception {

        // 08:00 Ана сравнява цените за STUDENT и PHD
        MvcTestResult phdPrice = mvc.get()
                .uri("/api/models/{name}/price", "maritsa-small-1")
                .param("tokens", "120000")
                .param("role", "PHD")
                .exchange();

        // В2: За PHD калкулаторът показва 8.40.
        assertThat(phdPrice)
                .hasStatus(200)
                .bodyJson()
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("8.40");

        MvcTestResult studentPrice = mvc.get()
                .uri("/api/models/{name}/price", "maritsa-small-1")
                .param("tokens", "120000")
                .param("role", "STUDENT")
                .exchange();

        assertThat(studentPrice)
                .hasStatus(200)
                .bodyJson()
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("6.00");

        // 08:00 Ана подава задача за 120 000 токена
        MvcTestResult response =
                submit("ana", "maritsa-small-1", 120_000);

        // В2: Задачата на Ана струва 6.00,
        // защото Ана е STUDENT с 50% отстъпка,
        // а PHD има 30% отстъпка.
        assertThat(response)
                .hasStatus(201)
                .bodyJson()
                .extractingPath("$.price")
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("6.00");

        Integer anaFirstJob = id(response);

        // 08:00 Ана стартира задачата
        assertThat(mvc.post()
                .uri("/api/jobs/{id}/start", anaFirstJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("RUNNING");

        // 08:00 Ана приключва задачата
        assertThat(mvc.post()
                .uri("/api/jobs/{id}/complete", anaFirstJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("COMPLETED");

        // 09:00 Ана опитва да подаде нова задача
        // за 100 000 токена на maritsa-small-1
        response = submit("ana", "maritsa-small-1", 100_000);

        // В3: Ана вече има 120 000 използвани токена.
        // Новите 100 000 биха направили 220 000,
        // което надвишава месечната квота от 200 000.
        assertThat(response)
                .hasStatus(409)
                .bodyJson()
                .extractingPath("$.error")
                .isEqualTo("Monthly quota exceeded");

        // 09:00 Ана опитва отново с 80 000 токена
        response = submit("ana", "maritsa-small-1", 80_000);

        assertThat(response)
                .hasStatus(201)
                .bodyJson()
                .extractingPath("$.price")
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("4.00");

        Integer anaSecondJob = id(response);

        // 09:00 Ана стартира новата задача
        assertThat(mvc.post()
                .uri("/api/jobs/{id}/start", anaSecondJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("RUNNING");

        // 10:00 Банката спира да работи
        // От този момент всяко плащане се отказва
        bankGoesDown();

        // 10:15 Ана опитва да приключи втората си задача
        // Банката отказва плащането
        assertThat(mvc.post()
                .uri("/api/jobs/{id}/complete", anaSecondJob))
                .hasStatus(409)
                .bodyJson()
                .extractingPath("$.error")
                .isEqualTo("Payment declined");

        // При отказано плащане задачата остава RUNNING
        assertThat(mvc.get()
                .uri("/api/jobs/{id}", anaSecondJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("RUNNING");

        // 10:20 Вера подава задача за 1 токен
        // на maritsa-small-2
        response = submit("vera", "maritsa-small-2", 1);

        // В4: Банката не работи, но цената на задачата
        // е 0.00 след закръгляване до два знака.
        // Затова системата не извършва плащане
        // и позволява задачата да приключи успешно.
        assertThat(response)
                .hasStatus(201)
                .bodyJson()
                .extractingPath("$.price")
                .convertTo(BIG_DECIMAL)
                .isEqualByComparingTo("0.00");

        Integer veraJob = id(response);

        // 10:20 Вера стартира задачата
        assertThat(mvc.post()
                .uri("/api/jobs/{id}/start", veraJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("RUNNING");

        // 10:20 Вера приключва задачата успешно
        // въпреки неработещата банка
        assertThat(mvc.post()
                .uri("/api/jobs/{id}/complete", veraJob))
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("COMPLETED");

        // 10:30 КОНТРОЛНА ТОЧКА - проверка на цялото табло

        // 1. Проверяваме ТОЧНО кои модели са заети
        MvcTestResult modelsResponse =
                mvc.get().uri("/api/models").exchange();

        assertThat(modelsResponse).hasStatus(200);

        List<String> busyModels = JsonPath.read(
                modelsResponse.getResponse().getContentAsString(),
                "$[?(@.busy == true)].name"
        );

        assertThat(busyModels)
                .containsExactlyInAnyOrder("maritsa-small-1");

        // 2. Проверяваме ВСИЧКИ задачи
        MvcTestResult jobsResponse =
                mvc.get().uri("/api/jobs").exchange();

        assertThat(jobsResponse)
                .hasStatus(200)
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .hasSize(3);

        String jobsJson =
                jobsResponse.getResponse().getContentAsString();

        List<String> anaFirstStatuses = JsonPath.read(
                jobsJson,
                "$[?(@.id == " + anaFirstJob + ")].status"
        );

        assertThat(anaFirstStatuses)
                .containsExactly("COMPLETED");

        List<String> anaSecondStatuses = JsonPath.read(
                jobsJson,
                "$[?(@.id == " + anaSecondJob + ")].status"
        );

        assertThat(anaSecondStatuses)
                .containsExactly("RUNNING");

        List<String> veraStatuses = JsonPath.read(
                jobsJson,
                "$[?(@.id == " + veraJob + ")].status"
        );

        assertThat(veraStatuses)
                .containsExactly("COMPLETED");

        // 3. Проверяваме токените на ВСИЧКИ клиенти
        MvcTestResult clientsResponse =
                mvc.get().uri("/api/clients").exchange();

        assertThat(clientsResponse).hasStatus(200);

        String clientsJson =
                clientsResponse.getResponse().getContentAsString();

        // В5: Ана има 120 000 изразходвани токена.
        // Втората задача за 80 000 остава RUNNING,
        // понеже банката отказва плащането.
        // Затова тези 80 000 токена още не се отчитат.
        List<Integer> anaTokens = JsonPath.read(
                clientsJson,
                "$[?(@.name == 'ana')].usedTokensThisMonth"
        );

        assertThat(anaTokens)
                .containsExactly(120_000);

        // В5: Вера има 1 използван токен.
        // Задачата е COMPLETED и токенът се отчита,
        // въпреки че цената е 0.00.
        List<Integer> veraTokens = JsonPath.read(
                clientsJson,
                "$[?(@.name == 'vera')].usedTokensThisMonth"
        );

        assertThat(veraTokens)
                .containsExactly(1);

        // Борис няма приключени задачи през деня.
        List<Integer> borisTokens = JsonPath.read(
                clientsJson,
                "$[?(@.name == 'boris')].usedTokensThisMonth"
        );

        assertThat(borisTokens)
                .containsExactly(0);

        // Проверяваме точно четирима клиенти
        // и изразходваните токени на всички тях.
        List<Integer> allTokens = JsonPath.read(
                clientsJson,
                "$[*].usedTokensThisMonth"
        );

        assertThat(allTokens)
                .containsExactlyInAnyOrder(120_000, 1, 0, 0);

    }

    // Отговорите на В2 (08:00), В3 (09:00), В4 (10:20) и В5 (10:30) се пишат при съответното събитие.

    // ==================== Ден 3. Следобедът ====================

    // Тест afternoon()

@Test
void afternoon() throws Exception {

    // 13:00 Acme подава задача за 1 500 000 токена
    // на rodopi-large-1 и я стартира
    MvcTestResult response =
            submit("acme", "rodopi-large-1", 1_500_000);

    assertThat(response)
            .hasStatus(201)
            .bodyJson()
            .extractingPath("$.price")
            .convertTo(BIG_DECIMAL)
            .isEqualByComparingTo("1620.00");

    Integer acmeFirstJob = id(response);

    assertThat(mvc.post()
            .uri("/api/jobs/{id}/start", acmeFirstJob))
            .hasStatus(200)
            .bodyJson()
            .extractingPath("$.status")
            .isEqualTo("RUNNING");


    // 13:10 Борис подава задача за 100 000 токена
    // на rodopi-large-1
    response = submit("boris", "rodopi-large-1", 100_000);

    assertThat(response)
            .hasStatus(201)
            .bodyJson()
            .extractingPath("$.price")
            .convertTo(BIG_DECIMAL)
            .isEqualByComparingTo("84.00");

    Integer borisJob = id(response);

    // 13:10 Борис се опитва да стартира задачата,
    // но моделът е зает от Acme.
    assertThat(mvc.post()
            .uri("/api/jobs/{id}/start", borisJob))
            .hasStatus(409)
            .bodyJson()
            .extractingPath("$.error")
            .isEqualTo("Model is busy");

    // 13:10 Борис отказва задачата си.
    assertThat(mvc.post()
            .uri("/api/jobs/{id}/cancel", borisJob))
            .hasStatus(200)
            .bodyJson()
            .extractingPath("$.status")
            .isEqualTo("CANCELED");


    // 13:30 Имейл сървърът спира да работи.
    emailGoesDown();


    // 13:45 Acme приключва задачата си.
    // В6: Неуспешното изпращане на имейл не отменя
    // приключването на задачата. Според EXT-01
    // задачата остава COMPLETED, а моделът се освобождава.
    assertThat(mvc.post()
            .uri("/api/jobs/{id}/complete", acmeFirstJob))
            .hasStatus(200)
            .bodyJson()
            .extractingPath("$.status")
            .isEqualTo("COMPLETED");


    // 14:00 Имейл сървърът отново работи.
    emailComesBack();

    // 14:00 КОНТРОЛНА ТОЧКА 1
    MvcTestResult modelsResponse =
            mvc.get().uri("/api/models").exchange();

    assertThat(modelsResponse).hasStatus(200);

    List<String> busyModels = JsonPath.read(
            modelsResponse.getResponse().getContentAsString(),
            "$[?(@.busy == true)].name"
    );

    assertThat(busyModels).isEmpty();

    MvcTestResult jobsResponse =
            mvc.get().uri("/api/jobs").exchange();

    assertThat(jobsResponse)
            .hasStatus(200)
            .bodyJson()
            .extractingPath("$")
            .asArray()
            .hasSize(2);

    String jobsJson =
            jobsResponse.getResponse().getContentAsString();

    List<String> acmeFirstStatuses = JsonPath.read(
            jobsJson,
            "$[?(@.id == " + acmeFirstJob + ")].status"
    );

    assertThat(acmeFirstStatuses)
            .containsExactly("COMPLETED");

    List<String> borisStatuses = JsonPath.read(
            jobsJson,
            "$[?(@.id == " + borisJob + ")].status"
    );

    assertThat(borisStatuses)
            .containsExactly("CANCELED");

    // Проверяваме токените на всички четирима клиенти.
    MvcTestResult clientsResponse =
            mvc.get().uri("/api/clients").exchange();

    assertThat(clientsResponse).hasStatus(200);

    String clientsJson =
            clientsResponse.getResponse().getContentAsString();

    List<Integer> acmeTokens = JsonPath.read(
            clientsJson,
            "$[?(@.name == 'acme')].usedTokensThisMonth"
    );

    assertThat(acmeTokens).containsExactly(1_500_000);

    List<Integer> allTokens = JsonPath.read(
            clientsJson, "$[*].usedTokensThisMonth"
    );

    assertThat(allTokens)
            .containsExactlyInAnyOrder(1_500_000, 0, 0, 0);



    // 14:30 Ана подава задача за 10 000 токена
    // на rodopi-large-1. Моделът е забранен за STUDENT.
    response = submit("ana", "rodopi-large-1", 10_000);

    assertThat(response)
    .hasStatus(409)
    .bodyJson()
    .extractingPath("$.error")
    .asString()
    .isNotBlank();


    // 15:30 Борис се опитва да стартира
    // вече отменената задача от 13:10.
    assertThat(mvc.post()
            .uri("/api/jobs/{id}/start", borisJob))
            .hasStatus(409)
            .bodyJson()
            .extractingPath("$.error")
            .isEqualTo("Job is not queued");


    // 17:00 Acme подава задача за точно
    // 1 000 000 токена на trakia-medium-1.
    response = submit("acme", "trakia-medium-1", 1_000_000);

    // В7: При 13:00 задачата е над 1 000 000 токена
    // и получава допълнителна отстъпка за обем.
    // При 17:00 токените са точно 1 000 000,
    // затова няма отстъпка за обем.
    assertThat(response)
            .hasStatus(201)
            .bodyJson()
            .extractingPath("$.price")
            .convertTo(BIG_DECIMAL)
            .isEqualByComparingTo("400.00");

    Integer acmeSecondJob = id(response);

    // 17:00 Acme стартира новата задача.
    assertThat(mvc.post()
            .uri("/api/jobs/{id}/start", acmeSecondJob))
            .hasStatus(200)
            .bodyJson()
            .extractingPath("$.status")
            .isEqualTo("RUNNING");


    // 18:00 КОНТРОЛНА ТОЧКА 2
    modelsResponse = mvc.get().uri("/api/models").exchange();

    assertThat(modelsResponse).hasStatus(200);

    busyModels = JsonPath.read(
            modelsResponse.getResponse().getContentAsString(),
            "$[?(@.busy == true)].name"
    );

    assertThat(busyModels)
            .containsExactlyInAnyOrder("trakia-medium-1");

    // Проверяваме трите задачи.
    jobsResponse = mvc.get().uri("/api/jobs").exchange();

    assertThat(jobsResponse)
            .hasStatus(200)
            .bodyJson()
            .extractingPath("$")
            .asArray()
            .hasSize(3);

    jobsJson = jobsResponse.getResponse().getContentAsString();

    acmeFirstStatuses = JsonPath.read(
            jobsJson,
            "$[?(@.id == " + acmeFirstJob + ")].status"
    );

    assertThat(acmeFirstStatuses)
            .containsExactly("COMPLETED");

    borisStatuses = JsonPath.read(
            jobsJson,
            "$[?(@.id == " + borisJob + ")].status"
    );

    assertThat(borisStatuses)
            .containsExactly("CANCELED");

    List<String> acmeSecondStatuses = JsonPath.read(
            jobsJson,
            "$[?(@.id == " + acmeSecondJob + ")].status"
    );

    assertThat(acmeSecondStatuses)
            .containsExactly("RUNNING");

    // Проверяваме токените на всички клиенти.
    clientsResponse = mvc.get().uri("/api/clients").exchange();

    assertThat(clientsResponse).hasStatus(200);

    clientsJson =
            clientsResponse.getResponse().getContentAsString();

    acmeTokens = JsonPath.read(
            clientsJson,
            "$[?(@.name == 'acme')].usedTokensThisMonth"
    );

    assertThat(acmeTokens).containsExactly(1_500_000);

    // Втората задача е RUNNING и токените ѝ
    // все още не са добавени към месечната употреба.
    allTokens = JsonPath.read(
            clientsJson,
            "$[*].usedTokensThisMonth"
    );

    assertThat(allTokens)
            .containsExactlyInAnyOrder(1_500_000, 0, 0, 0);
}
    // Отговорите на В6 (13:45) и В7 (17:00) се пишат при съответното събитие.
}
