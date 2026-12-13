#!/bin/bash
# Quick check that the Ubuntu environment works under proot.
echo "SELFTEST: inside proot"
uname -a
. /etc/os-release && echo "SELFTEST: distro $PRETTY_NAME"
echo "SELFTEST: uid $(id -u)"
if touch /root/workspace/.write-test && rm /root/workspace/.write-test; then
  echo "SELFTEST: workspace writable"
else
  echo "SELFTEST: workspace NOT writable"; exit 4
fi
if getent hosts pypi.org >/dev/null; then
  echo "SELFTEST: DNS ok"
else
  echo "SELFTEST: DNS FAILED"; exit 3
fi
echo "PROOT_OK"
