/**
 * Application layer: use-case orchestration and transaction boundaries ({@code @Transactional} lives only here). No remote calls or non-transactional MQ sends inside a transaction.
 */
package com.example.marketing.audience.application;
