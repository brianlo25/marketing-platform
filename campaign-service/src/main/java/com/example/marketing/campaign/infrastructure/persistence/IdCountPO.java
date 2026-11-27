package com.example.marketing.campaign.infrastructure.persistence;

import lombok.Getter;
import lombok.Setter;

/**
 * {@code GROUP BY} row: an id and a count.
 */
@Getter
@Setter
public class IdCountPO {

    private Long id;
    private long cnt;
}
