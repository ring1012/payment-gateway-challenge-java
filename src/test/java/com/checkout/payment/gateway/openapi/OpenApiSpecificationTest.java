package com.checkout.payment.gateway.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Validates the OpenAPI contract used by the payment gateway.
 */
class OpenApiSpecificationTest {

  /**
   * Verifies that the contract declares both payment endpoints.
   */
  @Test
  void openApiSpecification_containsPaymentEndpoints() {
    Map<String, Object> specification = loadSpecification();

    assertThat(specification.get("openapi")).isEqualTo("3.0.3");

    Map<String, Object> paths = asMap(specification.get("paths"));
    assertThat(paths).containsKeys("/payment", "/payment/{id}");
    assertThat(asMap(paths.get("/payment"))).containsKey("post");
    assertThat(asMap(paths.get("/payment/{id}"))).containsKey("get");
  }

  /**
   * Verifies that the request schema keeps the challenge validation rules.
   */
  @Test
  void openApiSpecification_declaresPaymentRequestRules() {
    Map<String, Object> schemas = asMap(asMap(loadSpecification().get("components"))
        .get("schemas"));
    Map<String, Object> request = asMap(schemas.get("PostPaymentRequest"));

    assertThat(request.get("required")).isEqualTo(List.of(
        "card_number", "expiry_month", "expiry_year", "currency", "amount", "cvv"));

    Map<String, Object> properties = asMap(request.get("properties"));
    assertThat(asMap(properties.get("card_number")).get("pattern"))
        .isEqualTo("^\\d{14,19}$");
    assertThat(asMap(properties.get("expiry_month")).get("minimum")).isEqualTo(1);
    assertThat(asMap(properties.get("expiry_month")).get("maximum")).isEqualTo(12);
    assertThat(asMap(properties.get("currency")).get("x-extensible-enum")).isNull();
    assertThat(asMap(properties.get("currency")).get("pattern")).isNull();
    assertThat(asMap(properties.get("currency")).get("description").toString())
        .contains("ISO 4217");
    assertThat(asMap(properties.get("cvv")).get("pattern")).isEqualTo("^\\d{3,4}$");

    Map<String, Object> response = asMap(schemas.get("PostPaymentResponse"));
    assertThat(asMap(asMap(response.get("properties")).get("status")).get("$ref"))
        .isEqualTo("#/components/schemas/PaymentStatus");
    assertThat(asMap(schemas.get("PaymentStatus")).get("enum"))
        .isEqualTo(List.of("Init", "Authorized", "Declined", "Rejected"));
  }

  /**
   * Verifies that payment creation requires an idempotency key.
   */
  @Test
  void openApiSpecification_requiresIdempotencyKeyForPaymentCreation() {
    Map<String, Object> post = asMap(asMap(asMap(loadSpecification().get("paths"))
        .get("/payment")).get("post"));

    Map<String, Object> parameter = asMap(((List<?>) post.get("parameters")).get(0));
    assertThat(parameter.get("name")).isEqualTo("Idempotency-Key");
    assertThat(parameter.get("in")).isEqualTo("header");
    assertThat(parameter.get("required")).isEqualTo(true);

    Map<String, Object> responses = asMap(post.get("responses"));
    assertThat(responses).containsKeys("201", "400");
    assertThat(responses).doesNotContainKey("502");
  }

  /**
   * Verifies that the retrieval endpoint documents its success and error responses.
   */
  @Test
  void openApiSpecification_declaresPaymentRetrievalResponses() {
    Map<String, Object> paths = asMap(loadSpecification().get("paths"));
    Map<String, Object> responses = asMap(
        asMap(asMap(paths.get("/payment/{id}")).get("get")).get("responses"));

    assertThat(responses).containsKeys("200", "400", "404");

    Map<String, Object> ok = asMap(responses.get("200"));
    Map<String, Object> okJson = asMap(asMap(ok.get("content")).get("application/json"));
    assertThat(asMap(okJson.get("schema")).get("$ref"))
        .isEqualTo("#/components/schemas/PostPaymentResponse");

    Map<String, Object> notFound = asMap(responses.get("404"));
    Map<String, Object> notFoundJson =
        asMap(asMap(notFound.get("content")).get("application/json"));
    assertThat(asMap(notFoundJson.get("schema")).get("$ref"))
        .isEqualTo("#/components/schemas/ErrorResponse");
  }

  /**
   * Loads the OpenAPI specification from the classpath.
   *
   * @return the parsed specification
   */
  private Map<String, Object> loadSpecification() {
    try (InputStream input = getClass().getResourceAsStream(
        "/openapi/payment-gateway.yaml")) {
      assertThat(input).isNotNull();
      return new Yaml().load(input);
    } catch (IOException ex) {
      throw new IllegalStateException("Unable to read OpenAPI specification", ex);
    }
  }

  /**
   * Casts a specification node to a map.
   *
   * @param value the specification node
   * @return the node as a map
   */
  @SuppressWarnings("unchecked")
  private Map<String, Object> asMap(Object value) {
    return (Map<String, Object>) value;
  }
}
