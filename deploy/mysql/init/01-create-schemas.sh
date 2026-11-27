#!/bin/bash
# Creates one schema per service and an account that can only access its own schema
# (CLAUDE.md 6.6: services never access another service's database). Runs once on first start.
set -euo pipefail

create_schema() {
  local schema="$1" user="$2" password="$3"
  mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" <<SQL
CREATE DATABASE IF NOT EXISTS \`${schema}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS '${user}'@'%' IDENTIFIED BY '${password}';
GRANT ALL PRIVILEGES ON \`${schema}\`.* TO '${user}'@'%';
SQL
  echo "created schema ${schema} for user ${user}"
}

create_schema mkt_campaign "${MKT_CAMPAIGN_DB_USERNAME}" "${MKT_CAMPAIGN_DB_PASSWORD}"
create_schema mkt_audience "${MKT_AUDIENCE_DB_USERNAME}" "${MKT_AUDIENCE_DB_PASSWORD}"
create_schema mkt_reach "${MKT_REACH_DB_USERNAME}" "${MKT_REACH_DB_PASSWORD}"
create_schema mkt_mock "${MKT_MOCK_DB_USERNAME}" "${MKT_MOCK_DB_PASSWORD}"
mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" -e "FLUSH PRIVILEGES;"
