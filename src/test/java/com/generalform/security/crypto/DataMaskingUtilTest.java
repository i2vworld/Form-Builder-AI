package com.generalform.security.crypto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DataMaskingUtilTest {

    @Test
    @DisplayName("emails are partially masked")
    void masksEmail() {
        assertThat(DataMaskingUtil.mask("john.doe@example.com")).isEqualTo("j***@example.com");
    }

    @Test
    @DisplayName("phone numbers keep only a hint")
    void masksPhone() {
        String masked = DataMaskingUtil.mask("call me at +91 98765 43210 please");
        assertThat(masked).doesNotContain("98765 43210");
        assertThat(masked).contains("***");
    }

    @Test
    @DisplayName("PAN and Aadhaar identifiers are masked")
    void masksIdentifiers() {
        String masked = DataMaskingUtil.mask("PAN ABCDE1234F and Aadhaar 1234-5678-9012");
        assertThat(masked).doesNotContain("1234F");
        assertThat(masked).doesNotContain("1234-5678-9012");
    }

    @Test
    @DisplayName("null and blank inputs are returned unchanged")
    void handlesNull() {
        assertThat(DataMaskingUtil.mask((String) null)).isNull();
        assertThat(DataMaskingUtil.mask("")).isEmpty();
    }
}
