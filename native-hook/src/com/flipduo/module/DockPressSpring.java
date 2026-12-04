// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

/** A critically damped rise and an underdamped return, retaining velocity on reversal. */
final class DockPressSpring {
    private final double frequency, decayRate, dampedFrequency, impulse;
    float position;
    private double velocity;
    private float target;
    private long frameTime;

    DockPressSpring(double response, double damping, double kick) {
        frequency = 2 * Math.PI / response;
        decayRate = frequency * damping;
        dampedFrequency = frequency * Math.sqrt(1 - damping * damping);
        impulse = kick * frequency;
    }

    void retarget(float next, long now, float durationScale) {
        advance(now, durationScale);
        if (next > 0f && target == 0f && position == 0f && velocity == 0d) {
            velocity = impulse;
        }
        target = next;
    }

    boolean advance(long now, float durationScale) {
        if (position == target && velocity == 0) {
            frameTime = now;
            return false;
        }
        double elapsed = (now - frameTime) / (1000d * durationScale);
        frameTime = now;
        double displacement = position - target;
        if (target > 0f) {
            double decay = Math.exp(-frequency * elapsed);
            double coefficient = velocity + frequency * displacement;
            displacement = (displacement + coefficient * elapsed) * decay;
            velocity = coefficient * decay - frequency * displacement;
        } else {
            double cosine = Math.cos(dampedFrequency * elapsed), sine = Math.sin(dampedFrequency * elapsed);
            double coefficient = (velocity + decayRate * displacement) / dampedFrequency;
            double decay = Math.exp(-decayRate * elapsed);
            double next = (displacement * cosine + coefficient * sine) * decay;
            velocity = (-displacement * sine + coefficient * cosine) * dampedFrequency * decay - decayRate * next;
            displacement = next;
        }
        if (Math.abs(displacement) < .002 && Math.abs(velocity) < .08) {
            position = target;
            velocity = 0;
            return false;
        }
        position = target + (float) displacement;
        return true;
    }

    void reset() { position = target = 0f; velocity = 0d; }
}
