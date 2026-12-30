#!/data/data/com.termux/files/usr/bin/bash
# Keep the Termux bridge (HTTP :8788 + WS PTY + TCP relay :8790) running.
cd /data/data/com.termux/files/home/projects/android-control-plane || exit 1
if curl -sf --max-time 2 http://127.0.0.1:8788/bridge/health >/dev/null 2>&1; then
  echo "bridge already up"
  exit 0
fi
nohup python3 bridge.py > /data/data/com.termux/files/usr/tmp/opencode/bridge.log 2>&1 &
sleep 1
curl -sf --max-time 3 http://127.0.0.1:8788/bridge/health && echo " bridge started"