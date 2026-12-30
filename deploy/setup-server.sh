#!/usr/bin/env bash
# One-time setup of a fresh Ubuntu VM (Oracle Cloud Always Free, ARM or x86). Run it ONCE as
# the default user (ubuntu) with sudo:   sudo bash setup-server.sh
# What it does, nothing else:
#   1. installs Docker Engine + Compose plugin from Docker's official apt repository;
#   2. opens ports 80 and 443 in the VM's own firewall (Oracle's Ubuntu images block them;
#      you still add the same two ports in the subnet's security list in the OCI console);
#   3. creates the "deploy" user (Docker access, SSH key login only) and /opt/testpilot.
# It creates no cloud resources and changes nothing in your Oracle account.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run with sudo"; exit 1; }

# 1. Docker (https://docs.docker.com/engine/install/ubuntu/)
if ! command -v docker >/dev/null; then
  apt-get update -q
  apt-get install -y -q ca-certificates curl
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  . /etc/os-release
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${VERSION_CODENAME} stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -q
  apt-get install -y -q docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi
systemctl enable --now docker

# 2. Firewall inside the VM: allow 80 and 443 just before Oracle's default REJECT rule.
#    (Oracle's Ubuntu images: ACCEPT established, icmp, lo, ssh, then REJECT everything.)
for port in 80 443; do
  if ! iptables -C INPUT -p tcp --dport "$port" -m state --state NEW -j ACCEPT 2>/dev/null; then
    reject="$(iptables -L INPUT --line-numbers -n | awk '$2=="REJECT"{print $1; exit}')"
    if [ -n "$reject" ]; then
      iptables -I INPUT "$reject" -p tcp --dport "$port" -m state --state NEW -j ACCEPT
    fi  # no REJECT rule: the port is already open in the VM
  fi
done
if command -v netfilter-persistent >/dev/null; then netfilter-persistent save; fi

# 3. Deploy user and folder. Add the GitHub Actions public key to its authorized_keys after,
#    prefixed with "restrict " (no port forwarding, agent forwarding or terminal for that key).
#    The deploy user can run Docker, which is as powerful as root on this VM: guard the key.
id deploy >/dev/null 2>&1 || adduser --disabled-password --gecos "" deploy
usermod -aG docker deploy
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
touch /home/deploy/.ssh/authorized_keys
chown deploy:deploy /home/deploy/.ssh/authorized_keys && chmod 600 /home/deploy/.ssh/authorized_keys
install -d -o deploy -g deploy /opt/testpilot /opt/testpilot/backups
install -d -m 700 -o deploy -g deploy /opt/testpilot/secrets

echo "Done. Docker $(docker --version | cut -d' ' -f3 | tr -d ,) on $(dpkg --print-architecture)."
echo "Next: docs/18-deployment.md §2 step 4 (.env and the App key in /opt/testpilot)."
