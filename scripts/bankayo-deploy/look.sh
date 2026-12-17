#!/usr/bin/env bash
#
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements. See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership. The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License. You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied. See the License for the
# specific language governing permissions and limitations
# under the License.
#
# Reports how Fineract runs on a VM, to fill in deploy.conf. Read-only: it changes nothing.
# Values that look like passwords, keys or tokens are masked. Read the output before you share it.

mask() {
  sed -E \
    -e 's/((pass(word|wd|phrase)?|pwd|secret|token|key|credential)[A-Za-z0-9_.-]*["'\'']?[=: ]+)("[^"]*"|'\''[^'\'']*'\''|[^[:space:]]+)/\1[masked]/Ig' \
    -e 's/([[:space:]]-p)("[^"]*"|'\''[^'\'']*'\''|[^[:space:]]+)/\1[masked]/g' \
    -e 's/([[:space:]](-u|--user)[ =]?[^:[:space:]]+:)[^[:space:]]+/\1[masked]/g' \
    -e 's#(://[^:/@[:space:]]+:)[^@[:space:]]+@#\1[masked]@#g'
}
title() { printf '\n== %s\n' "$*"; }

title "System"; grep PRETTY_NAME /etc/os-release; uname -m; free -h | head -2; df -h / /opt /var 2>/dev/null | sort -u
title "Java"; command -v java && java -version 2>&1 | head -2
title "Java processes"
for pid in $(pgrep -x java); do
  echo "pid $pid, user $(ps -o user= -p "$pid"), java $(readlink "/proc/$pid/exe"), folder $(readlink "/proc/$pid/cwd")"
  echo "  started by: $(sed -n 's/^0:://p' "/proc/$pid/cgroup" 2>/dev/null)"
  tr '\0' ' ' <"/proc/$pid/cmdline" | mask | cut -c1-2500; echo
  tr '\0' '\n' <"/proc/$pid/environ" 2>/dev/null | grep -E '^(FINERACT_(SERVER|HIKARI_JDBC|DEFAULT_TENANTDB_(NAME|HOSTNAME|PORT))|SPRING_PROFILES|fineract_tenants_(url|driver))' | mask
done
title "Services"
for unit in $(systemctl list-unit-files --type=service --no-legend 2>/dev/null | awk '{print $1}' | grep -iE 'fineract|mifos|bankayo|tomcat'); do
  echo "$unit: $(systemctl is-active "$unit")"; systemctl cat "$unit" 2>/dev/null | mask
done
title "Fineract JAR files"; find /opt /home /root /srv /var /usr/local -xdev -name '*fineract*.jar' -size +50M -printf '%TY-%Tm-%Td  %s  %u  %p\n' 2>/dev/null | sort -r | head -10
title "Database"
(command -v mariadb || command -v mysql) && "$(command -v mariadb || command -v mysql)" --version
command -v mariadb-dump mysqldump; systemctl is-active mariadb mysql 2>/dev/null
title "Backups"
# Where the nightly backup lives; give another path as the first argument if it moves.
backup_script="${1:-/opt/backup_dir/backup.sh}"
{ crontab -l; cat /etc/crontab /etc/cron.d/*; } 2>/dev/null | grep -v '^#' | grep -i backup | mask
if [ -f "$backup_script" ]; then
  stat -c '%U %a %n' "$backup_script"; echo "--- script"; mask <"$backup_script"; echo "--- newest files beside it"
  find "$(dirname "$backup_script")" -xdev -type f -printf '%TY-%Tm-%Td %TH:%TM  %s  %p\n' 2>/dev/null | sort -r | head -15
else
  echo "$backup_script not found"
fi
title "Ports"; ss -ltnp 2>/dev/null | grep -E 'java|mariadb|mysql|nginx|sshd|caddy|apache' | awk '{print $4, $6}'
title "Tools"; for t in curl flock setsid sha256sum gzip sudo visudo; do printf '%s=%s ' "$t" "$(command -v "$t" || echo MISSING)"; done; echo
