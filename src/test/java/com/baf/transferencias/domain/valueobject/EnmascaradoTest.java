package com.baf.transferencias.domain.valueobject;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EnmascaradoTest {

    @Test
    void muestraSoloLosUltimosCuatro() {
        assertThat(Enmascarado.ultimos4("00123456789")).isEqualTo("XXXX6789");
    }

    @Test
    void nuloOVacioNoRevelaNada() {
        assertThat(Enmascarado.ultimos4(null)).isEqualTo("XXXX");
        assertThat(Enmascarado.ultimos4(" ")).isEqualTo("XXXX");
    }

    @Test
    void elToStringDelDocumentoNoExponeElValorCompleto() {
        DocumentoCliente d = new DocumentoCliente("CC 1094887321");
        assertThat(d.toString()).isEqualTo("XXXX7321").doesNotContain("1094");
    }
}
