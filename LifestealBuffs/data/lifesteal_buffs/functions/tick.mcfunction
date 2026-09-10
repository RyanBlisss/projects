# 1) Read each player's MAX health (in health points, where 2 = 1 heart)
#    Store as integer in ls_maxhp (floors decimals if any)
execute as @a store result score @s ls_maxhp run attribute @s minecraft:generic.max_health get

# 2) POSITIVE BUFFS for high max hearts
# Order matters: highest first to avoid lower-level overwrites

# ≥ 30 hearts (≥ 60 hp): Speed II + Strength X (amplifier 9)
execute as @a if score @s ls_maxhp matches 60.. run effect give @s minecraft:speed 3 1 true
execute as @a if score @s ls_maxhp matches 60.. run effect give @s minecraft:strength 3 9 true

# ≥ 20 hearts (≥ 40 hp): Speed II + Strength III (amplifier 2)
execute as @a unless score @s ls_maxhp matches 60.. if score @s ls_maxhp matches 40.. run effect give @s minecraft:speed 3 1 true
execute as @a unless score @s ls_maxhp matches 60.. if score @s ls_maxhp matches 40.. run effect give @s minecraft:strength 3 2 true

# ≥ 18 hearts (≥ 36 hp): Speed II + Strength I (amplifier 0)
execute as @a unless score @s ls_maxhp matches 40.. if score @s ls_maxhp matches 36.. run effect give @s minecraft:speed 3 1 true
execute as @a unless score @s ls_maxhp matches 40.. if score @s ls_maxhp matches 36.. run effect give @s minecraft:strength 3 0 true

# ≥ 15 hearts (≥ 30 hp): Speed II
execute as @a unless score @s ls_maxhp matches 36.. if score @s ls_maxhp matches 30.. run effect give @s minecraft:speed 3 1 true

# Below 15 hearts: no speed/strength from this section (do nothing)


# 3) RESISTANCE when MAX hearts are below 10
# We grant Resistance equal to (10 - hearts).
# Convert ranges by health points:
#   9♥  = 18..19 hp → Res I (amp 0)
#   8♥  = 16..17 hp → Res II (amp 1)
#   7♥  = 14..15 hp → Res III (amp 2)
#   6♥  = 12..13 hp → Res IV (amp 3)
#   5♥  = 10..11 hp → Res V (amp 4)
#   4♥  = 8..9  hp → Res VI (amp 5)
#   3♥  = 6..7  hp → Res VII (amp 6)
#   2♥  = 4..5  hp → Res VIII (amp 7)
#   1♥  = ..3   hp → Res IX (amp 8)

execute as @a if score @s ls_maxhp matches 18..19 run effect give @s minecraft:resistance 3 0 true
execute as @a if score @s ls_maxhp matches 16..17 run effect give @s minecraft:resistance 3 1 true
execute as @a if score @s ls_maxhp matches 14..15 run effect give @s minecraft:resistance 3 2 true
execute as @a if score @s ls_maxhp matches 12..13 run effect give @s minecraft:resistance 3 3 true
execute as @a if score @s ls_maxhp matches 10..11 run effect give @s minecraft:resistance 3 4 true
execute as @a if score @s ls_maxhp matches 8..9   run effect give @s minecraft:resistance 3 5 true
execute as @a if score @s ls_maxhp matches 6..7   run effect give @s minecraft:resistance 3 6 true
execute as @a if score @s ls_maxhp matches 4..5   run effect give @s minecraft:resistance 3 7 true
execute as @a if score @s ls_maxhp matches ..3    run effect give @s minecraft:resistance 3 8 true

# If maxhp >= 20 (10+ hearts), we don't give Resistance at all.

