# Arena rebuild
Keep train-v0.1.4 as the frozen baseline. Develop on a separate branch.
New agents only consume acting-team observations, public map geometry as exposed
by the game, and native legal orders. Never probe occupancy of hidden tiles.
Do not train on holdout maps or label a timeout/error as a win. Swap sides and
compare within map/seed/income pairs. Report raw outcomes and replay status.
Match speed, simulated duration and wall duration are different. Protect original
game files, preserve raw evidence, and record failed hypotheses.
