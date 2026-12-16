package com.premiumcars.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.premiumcars.finance.FinanceDtos.Entry;

class FinanceCsvTest {

    @Test
    void testCell_Semicolon_Quoted() {
        assertThat(FinanceCsv.cell("Server; December")).isEqualTo("\"Server; December\"");
    }

    @Test
    void testCell_Quotes_DoubledAndQuoted() {
        assertThat(FinanceCsv.cell("The \"VM\"")).isEqualTo("\"The \"\"VM\"\"\"");
    }

    @Test
    void testCell_LeadingFormulaCharacter_Prefixed() {
        assertThat(FinanceCsv.cell("=SUM(A1)")).isEqualTo("'=SUM(A1)");
    }

    @Test
    void testCell_Null_Empty() {
        assertThat(FinanceCsv.cell(null)).isEmpty();
    }

    @Test
    void testAmount_Decimal_CommaWithTwoDecimals() {
        assertThat(FinanceCsv.amount(new BigDecimal("1234.5"))).isEqualTo("1234,50");
    }

    @Test
    void testBuild_OneEntry_BomHeaderAndRow() {
        Entry e = new Entry(1, FinanceKind.EXPENSE, 3, "Домейн", LocalDate.of(2026, 12, 1), new BigDecimal("12.00"),
                new BigDecimal("13.50"), "USD", "premiumcars.bg", 7L, "Kia Sportage", null, List.of(), "admin",
                Instant.parse("2026-12-01T10:00:00Z"));

        String csv = new String(FinanceCsv.build(List.of(e)), StandardCharsets.UTF_8);

        assertThat(csv).startsWith("﻿" + FinanceCsv.HEADER + "\r\n");
        assertThat(csv).endsWith("2026-12-01;Разход;Домейн;12,00;13,50;USD;premiumcars.bg;№ 7 Kia Sportage;admin\r\n");
    }
}
