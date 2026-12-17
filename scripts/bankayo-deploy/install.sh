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
# One-time setup on the production VM. Run it again to update the scripts; settings and keys are kept.
#
#   sudo ./install.sh "<public key of GitHub Actions>"
#
# It does not touch the Fineract service or the databases.

set -euo pipefail
[[ $EUID -eq 0 ]] || { echo "Run this with sudo" >&2; exit 1; }
KEY="${1:-}"
[[ "$KEY" =~ ^ssh-ed25519\ [A-Za-z0-9+/=]+(\ [A-Za-z0-9@._-]+)?$ ]] || { echo "Give the ssh-ed25519 public key in quotes" >&2; exit 1; }
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEPLOY_USER=bankayo-deploy
CONFIG_DIR=/etc/bankayo-deploy

install -o root -g root -m 0755 "$HERE/bankayo-deploy" /usr/local/sbin/bankayo-deploy
install -o root -g root -m 0755 "$HERE/ssh-entry" /usr/local/sbin/bankayo-deploy-ssh
install -d -o root -g root -m 0700 "$CONFIG_DIR" /var/lib/bankayo-deploy

[[ -e "$CONFIG_DIR/deploy.conf" ]] || install -o root -g root -m 0600 "$HERE/deploy.conf.example" "$CONFIG_DIR/deploy.conf"
if [[ ! -e "$CONFIG_DIR/db.cnf" ]]; then
  (umask 077; printf '[client]\nhost=localhost\nuser=CHANGE_ME\npassword="CHANGE_ME"\n' >"$CONFIG_DIR/db.cnf")
fi

id "$DEPLOY_USER" >/dev/null 2>&1 || useradd --system --create-home --home-dir "/home/$DEPLOY_USER" --shell /bin/bash "$DEPLOY_USER"
# The user cannot change its own key file, and the key can only start ssh-entry.
install -d -o root -g root -m 0755 "/home/$DEPLOY_USER" "/home/$DEPLOY_USER/.ssh"
printf 'restrict,command="/usr/local/sbin/bankayo-deploy-ssh" %s\n' "$KEY" >"/home/$DEPLOY_USER/.ssh/authorized_keys"
chmod 0644 "/home/$DEPLOY_USER/.ssh/authorized_keys"

SUDOERS="$(mktemp)"
printf '%s ALL=(root) NOPASSWD: /usr/local/sbin/bankayo-deploy check, /usr/local/sbin/bankayo-deploy deploy *\n' "$DEPLOY_USER" >"$SUDOERS"
visudo -cf "$SUDOERS" >/dev/null
install -o root -g root -m 0440 "$SUDOERS" /etc/sudoers.d/bankayo-deploy
rm -f "$SUDOERS"

echo "Installed. Now fill in $CONFIG_DIR/deploy.conf and $CONFIG_DIR/db.cnf, then run: sudo bankayo-deploy check"
