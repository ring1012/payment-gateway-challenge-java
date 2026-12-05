package com.checkout.payment.gateway.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Records metrics for API responses, including failures raised before controller invocation.
 */
@Component
public class PaymentApiMetricsFilter extends OncePerRequestFilter {

  private final MeterRegistry meterRegistry;

  /**
   * Creates the API metrics filter.
   *
   * @param meterRegistry the registry used to publish request metrics
   */
  public PaymentApiMetricsFilter(MeterRegistry meterRegistry) {
    this.meterRegistry = meterRegistry;
  }

  /**
   * Measures a payment endpoint request after its final HTTP status is known.
   *
   * @param request the incoming HTTP request
   * @param response the outgoing HTTP response
   * @param filterChain the remaining servlet filters
   * @throws ServletException when downstream request processing fails
   * @throws IOException when downstream request processing fails
   */
  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain filterChain) throws ServletException, IOException {
    String path = resolveMetricPath(request);
    if (path == null) {
      filterChain.doFilter(request, response);
      return;
    }

    Timer.Sample sample = Timer.start(meterRegistry);
    int status = HttpServletResponse.SC_OK;
    try {
      filterChain.doFilter(request, response);
    } catch (IOException | ServletException | RuntimeException ex) {
      status = response.getStatus() >= HttpServletResponse.SC_BAD_REQUEST
          ? response.getStatus() : HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
      throw ex;
    } finally {
      if (status == HttpServletResponse.SC_OK) {
        status = response.getStatus();
      }
      recordApiMetrics(request.getMethod(), path, status, sample);
    }
  }

  /**
   * Returns a low-cardinality endpoint path for supported payment API calls.
   *
   * @param request the incoming HTTP request
   * @return the normalized API path, or {@code null} for unrelated requests
   */
  private String resolveMetricPath(HttpServletRequest request) {
    String requestPath = request.getRequestURI().substring(request.getContextPath().length());
    if ("POST".equals(request.getMethod()) && "/payment".equals(requestPath)) {
      return "/payment";
    }
    if ("GET".equals(request.getMethod()) && requestPath.startsWith("/payment/")
        && requestPath.indexOf('/', "/payment/".length()) < 0) {
      return "/payment/{id}";
    }
    return null;
  }

  /**
   * Publishes the API request counter and duration with bounded-cardinality tags.
   *
   * @param method the HTTP method
   * @param path the normalized API path
   * @param status the final HTTP status
   * @param sample the request timer sample
   */
  private void recordApiMetrics(String method, String path, int status, Timer.Sample sample) {
    String httpStatus = Integer.toString(status);
    String outcome = status >= HttpServletResponse.SC_BAD_REQUEST ? "error" : "success";
    sample.stop(Timer.builder("payment.api.request.duration")
        .description("HTTP API request duration for payment endpoints")
        .tag("method", method)
        .tag("path", path)
        .tag("status", httpStatus)
        .tag("outcome", outcome)
        .register(meterRegistry));
    Counter.builder("payment.api.requests")
        .description("HTTP API request count for payment endpoints")
        .tag("method", method)
        .tag("path", path)
        .tag("status", httpStatus)
        .tag("outcome", outcome)
        .register(meterRegistry)
        .increment();
  }
}
