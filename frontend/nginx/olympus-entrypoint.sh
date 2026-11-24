#!/bin/sh
# ENTRYPOINT of the frontend image. The official /docker-entrypoint.sh renders /etc/nginx/templates only when its
# first argument is "nginx", but Heroku runs the image CMD through "/bin/sh -c '<CMD>'". That form (and an empty
# command) is normalised back to plain nginx; any other command (e.g. a debug shell) runs unchanged.
set -eu
if [ "$#" -eq 0 ]; then
  set -- nginx -g 'daemon off;'
elif [ "$1" = "/bin/sh" ] && [ "${2:-}" = "-c" ]; then
  case "${3:-}" in
    nginx*) set -- nginx -g 'daemon off;' ;;
    *) ;;
  esac
fi
exec /docker-entrypoint.sh "$@"
