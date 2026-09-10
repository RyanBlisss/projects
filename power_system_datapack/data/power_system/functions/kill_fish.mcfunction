
# Add 0.1 power => 1/10
scoreboard players add @s killFish 1

# Every 10 fish = +1 power
execute if score @s killFish matches 10.. run scoreboard players add @s power 1
execute if score @s killFish matches 10.. run scoreboard players set @s killFish 0
