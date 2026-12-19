#!/bin/sh
# Runs before nginx, at every start of the edge (compose.yaml mounts it into /docker-entrypoint.d). A cache left from before isn't counted
# until nginx has read it in, a minute after its start, and until then another 512 MB fit in beside it: an edge that was killed six times within a
# minute had 1.4 GB. So the cache begins empty, and what viewers ask for comes from storage once more.
set -eu
[ ! -d /var/cache/nginx/media ] || find /var/cache/nginx/media -mindepth 1 -delete
