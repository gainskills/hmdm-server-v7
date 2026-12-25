#!/bin/sh
/sbin/iptables -C PREROUTING -t nat -p tcp -m tcp --dport 443 -j REDIRECT --to-ports 8443 2>/dev/null || \
    /sbin/iptables -A PREROUTING -t nat -p tcp -m tcp --dport 443 -j REDIRECT --to-ports 8443
/sbin/iptables -C OUTPUT -t nat -o lo -p tcp -m tcp --dport 443 -j REDIRECT --to-ports 8443 2>/dev/null || \
    /sbin/iptables -A OUTPUT -t nat -o lo -p tcp -m tcp --dport 443 -j REDIRECT --to-ports 8443
