#!/bin/bash
set -euo pipefail

usage() {
    printf 'Usage: bash %s USER@WINDOWS-HOST [REMOTE-EQ-DIRECTORY] [LOCAL-TEST-DIRECTORY]\n' "$0"
}

if [[ ${1:-} == --help ]]; then
    usage
    exit 0
fi
if [[ $# -lt 1 || $# -gt 3 || $1 == -* ]]; then
    usage >&2
    exit 2
fi

remote_host=$1
remote_directory=${2:-'/C:/Users/Public/Daybreak Game Company/Installed Games/EverQuest'}
destination=${3:-"$HOME/Library/Application Support/EQConfigurationManager/everquest-test"}
remote_directory=${remote_directory%/}
# Quote brackets in the directory for the SFTP glob, leaving the filename glob active.
remote_directory=${remote_directory//\[/\\[}
remote_directory=${remote_directory//\]/\\]}

umask 077
mkdir -p -- "$destination"
staging=$(mktemp -d "$destination/.import.XXXXXXXX")
trap 'rm -rf -- "$staging"' EXIT

# Modern scp uses SFTP. The remote glob matches only top-level INIs with an underscore.
scp -- "$remote_host:$remote_directory/*_*.[iI][nN][iI]" "$staging/"

shopt -s nullglob
files=("$staging"/*_*.[iI][nN][iI])
if [[ ${#files[@]} -eq 0 ]]; then
    printf 'No matching INI files were downloaded.\n' >&2
    exit 1
fi
for file in "${files[@]}"; do
    target="$destination/${file##*/}"
    if [[ -d $target ]]; then
        printf 'Cannot replace a directory with a file: %s\n' "$target" >&2
        exit 1
    fi
    mv -f -- "$file" "$target"
done

printf 'Imported %s INI file(s) into %s. Click Refresh in EQ Configuration Manager.\n' "${#files[@]}" "$destination"
