
# Each tick add one to offline timer
execute as @a run scoreboard players add @s offlineTimer 1

# When offlineTimer = 36000 -> reduce power and reset
execute as @a if score @s offlineTimer matches 36000.. run scoreboard players remove @s power 1
execute as @a if score @s offlineTimer matches 36000.. run scoreboard players set @s offlineTimer 0
