
# requires /trigger revive set 1
scoreboard objectives add revive trigger

# revive command
execute as @p if score @p revive matches 1.. run scoreboard players add @p power -10
execute as @p if score @p revive matches 1.. run scoreboard players set @s power 5
execute as @p if score @p revive matches 1.. scoreboard players reset @p revive
