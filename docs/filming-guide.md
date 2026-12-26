# Filming guide

For U1, U2 and the demo. One session takes about 40 minutes with 100 shots. You need the phone, a tripod, a ball, a hoop, a 2 m tape measure and masking tape. The sleeve is not needed for U1.

## Place the camera

1. Put the tripod to the side of the shooter, level with the middle between the free throw line and the hoop, 7 to 8 m from the line between them. The sideline is often the right distance.
2. The phone lies on its side, at about the height of the chest, and level. Not tilted up.
3. In the picture there has to be: the whole body of the shooter with the feet, the hoop, the floor under the hoop, and at least 1.5 m of air above the hoop. The ball goes higher than you think.
4. The wall behind the ball should be calm. No second ball and no people behind the path of the ball. A window behind the hoop is bad.
5. Turn on all the lights. Use 60 frames per second if the light allows it. In poor light 30 is sharper.
6. Do not touch the tripod until the session is over. If it moved, start a new session.

## Before the first shot

1. The player signs the [consent form](consent-form.md). He gets a code, for example P01. No names on the video.
2. Put a piece of masking tape on the floor where the player stands.
3. Start the recording. One of you holds the tape measure upright on that mark for 5 seconds, with the 2 m end clear to see. This gives the exact scale. If the player does not stand on the free throw line, measure the distance along the floor from the mark to the point under the middle of the rim and write it down.
4. With a sleeve: arm hanging down and still for 3 seconds, then five slow bends of the elbow and the wrist, then still again. Then tap the hand sensor on the ball three times in front of the camera.

## The shots

- Ten shots, then a break of a minute. Stop the recording every 20 to 25 shots, so that one mistake does not cost everything.
- Hold the ball still for a second before every shot.
- One ball only. The person who returns the ball waits until the ball has landed.
- A second person presses **Made** or **Missed** in the app after every shot, without moving the phone. If that shakes the tripod, only write on paper.
- He also writes on paper: shot number, made or missed, and off the backboard or not.
- Shoot as usual. Misses are needed too. Below 10 made and 10 missed shots nothing can be compared.

## After the session

1. Look at one recording before you leave the court. Can you see the ball in the air on every shot? If you have a laptop with you, run `python check_session.py` on the folder.
2. Copy the session folder to the team folder. Not to the Drive folder that is open to everyone with the link.
3. Compare the marks of the app with the paper list. Without marks, write the paper list into `<session>_labels.csv` with the columns `shot` and `made`.
4. Mark the court and run the analysis, see [analysis/README.md](../analysis/README.md).
5. Watch the `_check.mp4` video. Every shot has to be found once, and the word release has to come when the ball leaves the hand.
