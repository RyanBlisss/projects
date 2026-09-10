# Setup once on /reload or world load
scoreboard objectives add ls_maxhp dummy "Max HP (Health Points)"
tellraw @a [{"text":"[LifestealBuffs] ","color":"gold"},{"text":"Loaded. Effects are based on MAX hearts.","color":"yellow"}]

