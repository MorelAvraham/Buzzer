# Who measures what

| Measure | Camera | Sleeve |
|---|---|---|
| Made or missed | Yes | No |
| Release height | Yes, in metres | No |
| Arc of the ball | Yes | No |
| Legs and back posture | Yes, from a body pose model | No |
| Release time | Yes, one frame every 33 ms | Yes, expected to be more exact |
| Elbow angle | Check only | Yes |
| Wrist snap | No | Yes |
| Vibration feedback | No | Yes, stage 2 only |

## How each measure is found

The methods below are written in `vision/` and `analysis/`. They were checked on one public video clip and on made up data. They have not been checked on our own recordings, that is what U1 to U3 are for.

- **Made or missed.** The video analysis follows the ball and checks if it falls out of the net after it came down to the rim. A ball that falls in front of the rim or behind it can look the same from the side, so the marks are checked by hand.
- **Release height.** The rim is 3.05 m above the floor. The distance in pixels between the rim and the floor gives the number of metres per pixel. This is right only if the shooter and the hoop are at the same distance from the camera. With four marked points, two at the hoop and two at the free throw line, the script corrects for that. U1 checks both.
- **Arc of the ball.** A parabola through all frames of the flight, in metres. It gives the release angle and speed, the highest point, and the angle and place at the rim.
- **Legs and back posture.** MediaPipe Pose gives the body points per frame. From them we compute the knee angles and the angle of the back. See [vision/README.md](../vision/README.md).
- **Release time, camera.** The first frame in which the ball is away from both wrists. At 30 frames per second a frame lasts about 33 ms, so this time is only known to about 33 ms.
- **Release time, sleeve.** Found from the hand sensor. The sensor samples much faster than the camera, so we expect it to be more exact. U2 checks this.
- **Elbow angle.** From the upper-arm and forearm sensors (stage 2), with `analysis/joint_angle.py`. The camera can only check it, because the arm is often hidden or seen at an angle.
- **Wrist snap.** From the forearm and hand sensors (stage 2). In stage 1 there is only the hand sensor, so we use the peak turning speed of the hand as a first estimate.

## Camera values as labels

The camera values are also the labels used to train and test the sleeve models. For example, the release frame from the video is the label for the sleeve release time model in U2.
