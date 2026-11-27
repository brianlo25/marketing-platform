package com.example.marketing.reach.domain.message;

/**
 * Receipt types of {@code MKT_REACH_RECEIPT} and the state each one moves a message to.
 */
public enum ReceiptType {
    DELIVERED(MessageStatus.DELIVERED),
    DELIVERY_FAILED(MessageStatus.FAILED),
    OPENED(MessageStatus.OPENED),
    CLICKED(MessageStatus.CLICKED);

    private final MessageStatus target;

    ReceiptType(MessageStatus target) {
        this.target = target;
    }

    public MessageStatus target() {
        return target;
    }

    public static ReceiptType parse(String value) {
        for (ReceiptType type : values()) {
            if (type.name().equals(value)) {
                return type;
            }
        }
        return null;
    }
}
