package com.mabang;

import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：真实商品图由本地静态资源同源提供，运行时不访问 1688；源图 404 的那张明确缺失，不用替代图。
 */
class ImageServingApiTest extends ApiTestSupport {

    @Test
    void cached_real_product_image_is_served_locally_without_operator_header() {
        ResponseEntity<byte[]> response = rest.getForEntity(
                "http://localhost:" + port + "/images/1688/962583634459.jpg", byte[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().toString()).startsWith("image/jpeg");
        byte[] bytes = response.getBody();
        assertThat(bytes).isNotNull();
        assertThat(bytes.length).isGreaterThan(10_000);
        assertThat(bytes[0] & 0xff).isEqualTo(0xff);
        assertThat(bytes[1] & 0xff).isEqualTo(0xd8);
        assertThat(bytes[2] & 0xff).isEqualTo(0xff);
    }

    @Test
    void another_cached_offer_image_is_also_served_locally() {
        ResponseEntity<byte[]> response = rest.getForEntity(
                "http://localhost:" + port + "/images/1688/1102741032048.jpg", byte[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().length).isGreaterThan(10_000);
    }

    @Test
    void missing_source_image_returns_404_and_no_substitute_image_is_invented() {
        ResponseEntity<String> response = get("/images/1688/1043822428588.jpg", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
