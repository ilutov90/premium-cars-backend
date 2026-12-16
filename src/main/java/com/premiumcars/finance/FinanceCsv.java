package com.premiumcars.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.premiumcars.finance.FinanceDtos.Entry;

/**
 * The entries as CSV for Excel in Bulgarian: UTF-8 with a BOM, ";" between cells, decimal commas, Bulgarian headers
 * (the file is for the business, like the admin panel's texts).
 */
final class FinanceCsv {

    static final String HEADER = "Дата;Вид;Категория;Сума EUR;Оригинална сума;Валута;Описание;Поръчка;Добавил";

    private FinanceCsv() {
    }

    static byte[] build(List<Entry> entries) {
        StringBuilder csv = new StringBuilder("﻿").append(HEADER).append("\r\n");
        for (Entry e : entries) {
            String order = e.orderId() == null ? null
                    : "№ " + e.orderId() + (e.orderTitle() == null ? "" : " " + e.orderTitle());
            csv.append(String.join(";", String.valueOf(e.date()),
                    e.kind() == FinanceKind.INCOME ? "Приход" : "Разход", cell(e.categoryName()),
                    amount(e.amountEur()), amount(e.originalAmount()), cell(e.originalCurrency()),
                    cell(e.description()), cell(order), cell(e.createdBy()))).append("\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** An amount with a decimal comma ("1234,50"); empty for null. */
    static String amount(BigDecimal value) {
        return value == null ? "" : value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    /** A text cell: quoted when it needs it; a leading =, +, - or @ is prefixed with ' so Excel does not run it. */
    static String cell(String value) {
        if (value == null) {
            return "";
        }
        String s = value;
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.contains(";") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
