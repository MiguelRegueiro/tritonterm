# Register the Android folders and migrate the paths from the old home shortcuts.
begin
    set -l storage "$argv[1]"
    set -l xdg_base "$storage"
    if test "$HOME/Shared" -ef "$storage"
        set xdg_base '$HOME/Shared'
    end
    set -l config "$HOME/.config"
    if set -q XDG_CONFIG_HOME[1]; and string match -q '/*' -- "$XDG_CONFIG_HOME"
        set config "$XDG_CONFIG_HOME"
    end
    set -l file "$config/user-dirs.dirs"
    if test -L "$file"; or begin; test -e "$file"; and not test -f "$file"; end
        return
    end
    set -l lines
    if test -f "$file"
        test -r "$file"; or return
        while read -l line
            set -a lines "$line"
        end < "$file"
    end
    set -l changed 0
    for mapping in Downloads:Download:DOWNLOAD Documents:Documents:DOCUMENTS Pictures:Pictures:PICTURES Music:Music:MUSIC Videos:Movies:VIDEOS
        set -l fields (string split : -- "$mapping")
        test -d "$storage/$fields[2]"; or continue
        set -l key "XDG_$fields[3]_DIR"
        set -l entry "$key=\"$xdg_base/$fields[2]\""
        set -l old_home "$HOME/$fields[1]"
        set -l old_value "$key=\""'$HOME/'"$fields[1]\""
        set -l old_android "$key=\""'$HOME/Android/'"$fields[2]\""
        set -l index 0
        set -l present 0
        for line in $lines
            set index (math $index + 1)
            string match -rq "^[[:blank:]]*$key"'[[:blank:]]*=' -- "$line"; or continue
            set present 1
            test "$line" != "$entry"; or continue
            if test "$line" = "$key=\"$storage/$fields[2]\""
                set lines[$index] "$entry"
                set changed 1
            else if test "$line" = "$old_value"; and not test -e "$old_home"; and not test -L "$old_home"
                set lines[$index] "$entry"
                set changed 1
            else if test "$line" = "$old_android"; and not test -e "$HOME/Android"; and not test -L "$HOME/Android"
                set lines[$index] "$entry"
                set changed 1
            end
        end
        if test "$present" = 0
            set -a lines "$entry"
            set changed 1
        end
    end
    if test "$changed" = 1; and command mkdir -p -- "$config"
        set -l tmp (command mktemp "$config/.tritonterm-user-dirs.XXXXXX"); or return
        if not printf '%s\n' $lines > "$tmp"; or not command mv -fT -- "$tmp" "$file"
            command rm -f -- "$tmp"
        end
    end
end
