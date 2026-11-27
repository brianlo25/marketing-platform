#!/bin/sh
# Creates the platform topics with their RocketMQ 5 message types (docs/design/04-mq.md sections 2 and 8).
# Idempotent: updateTopic creates or updates.
set -eu

MQADMIN="${ROCKETMQ_HOME}/bin/mqadmin"

create_topic() {
  topic="$1"; queues="$2"; type="$3"
  attempt=1
  until sh "$MQADMIN" updateTopic -n "$NAMESRV_ADDR" -b "$BROKER_ADDR" -t "$topic" \
      -r "$queues" -w "$queues" -a "+message.type=$type" >/dev/null 2>&1; do
    if [ "$attempt" -ge 30 ]; then
      echo "failed to create topic $topic" >&2
      exit 1
    fi
    attempt=$((attempt + 1))
    sleep 2
  done
  echo "topic $topic ($type, $queues queues) ready"
}

create_topic MKT_USER_EVENT              8  NORMAL
create_topic MKT_CAMPAIGN_PARTICIPATED   16 TRANSACTION
create_topic MKT_REWARD_GRANT            8  NORMAL
create_topic MKT_CAMPAIGN_STATUS_CHANGED 8  NORMAL
create_topic MKT_COUPON_EXPIRING         8  NORMAL
create_topic MKT_COUPON_REDEEMED         8  NORMAL
create_topic MKT_REACH_DISPATCH          16 NORMAL
create_topic MKT_REACH_DELAYED           8  DELAY
create_topic MKT_REACH_RECEIPT           8  NORMAL
create_topic MKT_AUDIENCE_PROFILE_CHANGED 8  NORMAL
create_topic MKT_REACH_RECORD_CHANGED    8  NORMAL
