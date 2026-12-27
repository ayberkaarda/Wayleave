#!/bin/sh
# Fills the sample tenant through the public API, so that the console has something to show. Does nothing the second time.
set -eu

[ -n "$KEY" ] || { echo "There is no sample key, so there is no sample data."; exit 0; }

call() { # method, path, body, [key]
  curl -sSf --retry 5 -X "$1" "$API$2" -H "Authorization: Bearer ${4:-$KEY}" -H 'Content-Type: application/json' \
    --data "$3" || { echo "Failed: $1 $2 $3" >&2; exit 1; }
}
field() { sed "s/.*\"$1\":\"\([^\"]*\)\".*/\1/"; }

# The blocked users are the last step, so their presence means that everything is there.
case "$(curl -sSf --retry 5 "$API/v1/relationships?relation=blocked" -H "Authorization: Bearer $KEY")" in
  *'#blocked@user:kit'*) echo "Sample data is already there."; exit 0 ;;
esac
done=$(curl -sSf --retry 5 "$API/v1/schema/versions?limit=1" -H "Authorization: Bearer $KEY" |
  sed -n 's/.*"version":\([0-9]*\).*/\1/p')

schema() { # version. Skips what an interrupted run has done already.
  body="{\"source\":\"$(awk '{printf "%s\\n", $0}')\"}"
  [ "${done:-0}" -ge "$1" ] || call PUT /v1/schema "$body" > /dev/null
}
new_key() { # name. Replaces the key of an interrupted run, because nobody knows its secret any more.
  keys=$(call GET /v1/keys '')
  for id in $(echo "$keys" | tr '}' '\n' | grep "\"name\":\"$1\"" | field id); do
    call DELETE "/v1/keys/$id" '' > /dev/null
  done
  created=$(call POST /v1/keys "{\"name\":\"$1\",\"role\":\"WRITER\"}")
  echo "$created" | field secret
}
write() { # key, operation, relationships...
  key=$1 operation=$2 changes=
  shift 2
  for one in "$@"; do changes="$changes,{\"operation\":\"$operation\",\"relationship\":\"$one\"}"; done
  call POST /v1/relationships/write "{\"changes\":[${changes#,}]}" "$key" > /dev/null
}

schema 1 << 'EOF'
type user {}
type group {
  relation member: user | group#member
}
type document {
  relation owner: user
  relation viewer: user | group#member
  permission edit = owner
  permission view = viewer + owner
}
EOF

people=$(new_key "People directory")
docs=$(new_key "Docs app")
[ -n "$people" ] && [ -n "$docs" ] || { echo "Failed: no keys for the sample data" >&2; exit 1; }
write "$people" TOUCH group:eng#member@user:mira group:eng#member@user:juno group:eng#member@user:teo \
  group:design#member@user:ines group:design#member@user:kit group:staff#member@group:eng#member \
  group:staff#member@group:design#member group:staff#member@user:arlo

schema 2 << 'EOF'
type user {}
type group {
  relation member: user | group#member
}
type folder {
  relation parent: folder
  relation owner: user
  relation viewer: user | group#member
  permission view = viewer + owner + parent->view
  permission edit = owner + parent->edit
}
type document {
  relation parent: folder
  relation owner: user
  relation editor: user | group#member
  relation viewer: user | group#member
  permission edit = editor + owner
  permission view = viewer + editor + owner + parent->view
}
EOF

write "$docs" TOUCH folder:launch#parent@folder:company folder:company#viewer@group:eng#member \
  folder:launch#owner@user:ines folder:launch#viewer@user:kit folder:company#owner@user:arlo \
  document:roadmap#parent@folder:launch document:pricing#parent@folder:launch \
  document:roadmap#editor@user:arlo document:pricing#editor@user:arlo \
  document:handbook#parent@folder:company document:handbook#viewer@group:staff#member \
  document:retro#parent@folder:launch document:retro#owner@user:mira
# Twelve folders inside each other, for a long explanation.
parent=folder:company
for name in regions europe nordics sweden stockholm office floor-4 room-12 cabinet shelf box; do
  write "$docs" TOUCH "folder:$name#parent@$parent"
  parent=folder:$name
done
write "$docs" TOUCH "document:floor-plan#parent@$parent"
for n in $(seq 1 40); do set -- "$@" "group:partners#member@user:guest-$(printf '%02d' "$n")"; done
write "$people" TOUCH "$@"
write "$docs" TOUCH document:pricing#viewer@group:partners#member

schema 3 << 'EOF'
type user {}
type group {
  relation member: user | group#member
}
type folder {
  relation parent: folder
  relation owner: user
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission view = viewer + owner + parent->view
  permission edit = (owner + parent->edit) - blocked
}
type document {
  relation parent: folder
  relation owner: user
  relation editor: user | group#member
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission edit = (editor + owner) - blocked
  permission view = (viewer + editor + owner + parent->view) - blocked
}
EOF
write "$docs" TOUCH document:roadmap#blocked@user:teo
write "$docs" TOUCH folder:launch#blocked@user:kit
echo "Sample data is there."
