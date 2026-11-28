#!/bin/sh
# Creates the platform topics with their RocketMQ 5 message types (docs/design/04-mq.md sections 2 and 8).
# Idempotent: updateTopic creates or updates.
#
# mqadmin exits with 0 even when a command fails, so success is read from its output: updateTopic prints
# "success", topicRoute prints the route with "brokerDatas".
set -eu

MQADMIN="${ROCKETMQ_HOME}/bin/mqadmin"

create_topic() {
  topic="$1"; queues="$2"; type="$3"
  attempt=1
  until sh "$MQADMIN" updateTopic -n "$NAMESRV_ADDR" -b "$BROKER_ADDR" -t "$topic" \
      -r "$queues" -w "$queues" -a "+message.type=$type" 2>&1 | grep -q "success"; do
    if [ "$attempt" -ge 60 ]; then
      echo "failed to create topic $topic" >&2
      exit 1
    fi
    attempt=$((attempt + 1))
    sleep 3
  done
  echo "topic $topic ($type, $queues queues) created"
}

has_route() {
  sh "$MQADMIN" topicRoute -n "$NAMESRV_ADDR" -t "$1" 2>&1 | grep -q "brokerDatas"
}

TOPICS="
MKT_USER_EVENT 8 NORMAL
MKT_CAMPAIGN_PARTICIPATED 16 TRANSACTION
MKT_REWARD_GRANT 8 NORMAL
MKT_CAMPAIGN_STATUS_CHANGED 8 NORMAL
MKT_COUPON_EXPIRING 8 NORMAL
MKT_COUPON_REDEEMED 8 NORMAL
MKT_REACH_DISPATCH 16 NORMAL
MKT_REACH_DELAYED 8 DELAY
MKT_REACH_RECEIPT 8 NORMAL
MKT_AUDIENCE_PROFILE_CHANGED 8 NORMAL
MKT_REACH_RECORD_CHANGED 8 NORMAL
"

echo "$TOPICS" | while read -r topic queues type; do
  if [ -n "$topic" ]; then
    create_topic "$topic" "$queues" "$type"
  fi
done

# A topic created while the broker is still loading its configuration can be lost even though updateTopic
# reported success: check every route in the name server and create the missing ones again.
round=1
while :; do
  missing=0
  for topic in $(echo "$TOPICS" | awk 'NF {print $1}'); do
    if ! has_route "$topic"; then
      missing=$((missing + 1))
      line=$(echo "$TOPICS" | awk -v t="$topic" '$1 == t')
      echo "topic $topic has no route yet; creating it again"
      create_topic $line
    fi
  done
  if [ "$missing" -eq 0 ]; then
    break
  fi
  if [ "$round" -ge 10 ]; then
    echo "topics still missing after $round rounds" >&2
    exit 1
  fi
  round=$((round + 1))
  sleep 5
done
echo "all topics have routes"
