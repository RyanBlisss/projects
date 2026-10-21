#!/bin/zsh
# Runs a command that opens the Minecraft window (e.g. ./gradlew runClient ...) and moves that window to an
# AeroSpace workspace (default 4) the moment it appears, then gives focus back to what you had focused —
# so test runs don't take over the workspace you're working on.
#
#   scripts/offscreen.sh ./gradlew runClient -PflatlineProbe -Pcompat_mods=false
#   REDLINE_WORKSPACE=6 scripts/offscreen.sh ./gradlew runClient -PdevTest
#
# Without AeroSpace it just runs the command.
workspace=${REDLINE_WORKSPACE:-4}

if ! command -v aerospace >/dev/null; then
	exec "$@"
fi

# AeroSpace's CLI can hang when its server is busy: every call gets 3 s, then we go on without it.
aero() {
	aerospace "$@" 2>/dev/null &
	local pid=$!
	( sleep 3; kill $pid 2>/dev/null ) &
	local guard=$!
	wait $pid
	local result=$?
	kill $guard 2>/dev/null
	return $result
}

windows() {
	aero list-windows --all --format '%{window-id}|%{app-name}|%{window-title}'
}

before=$(windows | cut -d'|' -f1)
focused=$(aero list-windows --focused --format '%{window-id}')

"$@" </dev/null &
cmd=$!

# Watch for the game's window (a java process; title "Minecraft ...") for as long as the command runs.
(
	while kill -0 $cmd 2>/dev/null; do
		id=$(windows | grep -i -E '\|(java|minecraft)[^|]*\|' | cut -d'|' -f1 | while read w; do
			print -l -- ${(f)before} | grep -qx -- "$w" || echo "$w"
		done | head -1)
		if [[ -n $id ]]; then
			aero move-node-to-workspace --window-id "$id" "$workspace" \
				&& echo "[offscreen] moved the game window to workspace $workspace" >&2
			[[ -n $focused ]] && aero focus --window-id "$focused"
			exit 0
		fi
		sleep 0.2
	done
) &
watcher=$!

wait $cmd
status=$?
kill $watcher 2>/dev/null
exit $status
