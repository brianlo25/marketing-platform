package com.example.marketing.reach.domain.template;

/**
 * Placeholder syntax or variable name error in a template text.
 */
public class TemplateSyntaxException extends RuntimeException {

    public TemplateSyntaxException(String message) {
        super(message);
    }
}
