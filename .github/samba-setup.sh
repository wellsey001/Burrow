#!/bin/bash
# A Samba server laid out like an Unraid box, for the network tests.
#   media:  big.bin (48 MB, byte i = i % 251), Album/one.txt, Album/Disc 2/two.txt
#   backup: empty
# User "wellsey", password "secret", can read and write both.
set -e
sudo apt-get update -qq
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq samba >/dev/null
sudo useradd -M -s /usr/sbin/nologin wellsey
(echo secret; echo secret) | sudo smbpasswd -s -a wellsey
sudo mkdir -p /srv/media "/srv/media/Album/Disc 2" /srv/backup
python3 -c "
import sys
n = 48 * 1024 * 1024
sys.stdout.buffer.write(bytes(i % 251 for i in range(n)))
" | sudo tee /srv/media/big.bin >/dev/null
echo one | sudo tee /srv/media/Album/one.txt >/dev/null
echo two | sudo tee "/srv/media/Album/Disc 2/two.txt" >/dev/null
sudo chown -R wellsey:wellsey /srv/media /srv/backup
sudo chmod -R 777 /srv/media /srv/backup
sudo tee /etc/samba/smb.conf >/dev/null <<'CONF'
[global]
   workgroup = WORKGROUP
   server role = standalone server
   map to guest = Bad User
   server min protocol = SMB2
[media]
   path = /srv/media
   browseable = yes
   read only = no
   valid users = wellsey
   create mask = 0777
   directory mask = 0777
[backup]
   path = /srv/backup
   browseable = yes
   read only = no
   valid users = wellsey
   create mask = 0777
   directory mask = 0777
CONF
sudo systemctl restart smbd
ls -la /srv/media
