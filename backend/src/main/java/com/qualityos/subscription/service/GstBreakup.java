package com.qualityos.subscription.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Splits an invoice's GST by comparing the seller's state, from its GSTIN, with the place of supply: the state in the
 * buyer's GSTIN, or, for a buyer without one, the state they gave; with neither, the seller's own state, as GST law has
 * it when no address is on record. Without the seller's GSTIN nothing can be compared, so the invoice shows one GST line
 * and is listed for review. An accountant must review this before it is relied on: it does not cover exemptions, SEZ
 * supplies or exports.
 *
 * @param placeOfSupply the two-digit state code of the place of supply, when known
 */
public record GstBreakup(String treatment, String placeOfSupply, BigDecimal cgst, BigDecimal sgst, BigDecimal igst) {

    private static final int STATE_CODE_LENGTH = 2;
    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    public static GstBreakup of(String sellerGstin, String buyerGstin, BigDecimal tax) {
        return of(sellerGstin, buyerGstin, null, tax);
    }

    public static GstBreakup of(String sellerGstin, String buyerGstin, String buyerState, BigDecimal tax) {
        String seller = stateCode(sellerGstin);
        String buyer = stateCode(buyerGstin);
        if (buyer == null && stateCode(buyerState) != null) {
            buyer = buyerState;
        }
        if (seller == null) {
            return new GstBreakup("UNDETERMINED", buyer, null, null, null);
        }
        if (buyer == null) {
            buyer = seller;
        }
        if (!seller.equals(buyer)) {
            return new GstBreakup("INTER_STATE", buyer, null, null, tax);
        }
        BigDecimal half = tax.divide(TWO, 2, RoundingMode.HALF_UP);
        return new GstBreakup("INTRA_STATE", buyer, half, tax.subtract(half), null);
    }

    private static String stateCode(String gstin) {
        if (gstin == null || gstin.length() < STATE_CODE_LENGTH) {
            return null;
        }
        String code = gstin.substring(0, STATE_CODE_LENGTH);
        return code.chars().allMatch(Character::isDigit) ? code : null;
    }
}
