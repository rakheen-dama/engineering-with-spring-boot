package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecretsCipherTest {

    private static SecretsCipher cipher(String key) {
        return new SecretsCipher(new PaymentsProperties(key, null, null, null, null, false, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0123456789abcdef0123456789abcdef", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"})
    void opensForItsOwnerOnly(String key) {
        var cipher = cipher(key);
        var sealed = cipher.seal("m_1", "secret");

        assertThat(cipher.open("m_1", sealed)).isEqualTo("secret");
        assertThat(cipher.seal("m_1", "secret").nonce()).as("a fresh nonce each time").isNotEqualTo(sealed.nonce());
        assertThatThrownBy(() -> cipher.open("m_2", sealed)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aWrongKeyStopsTheStartWithoutRepeatingIt() {
        assertThatThrownBy(() -> cipher("not-hex-but-secret")).hasMessageContaining("16 or 32 bytes").hasMessageNotContaining("secret-")
                .hasNoCause();
        assertThatThrownBy(() -> cipher("abcd")).hasMessageContaining("16 or 32 bytes");
    }
}
