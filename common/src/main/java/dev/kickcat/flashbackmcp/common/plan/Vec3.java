package dev.kickcat.flashbackmcp.common.plan;

/** Immutable 3D vector (Minecraft world coordinates). */
public record Vec3(double x, double y, double z) {

    public static final Vec3 ZERO = new Vec3(0, 0, 0);

    public Vec3 add(Vec3 o) {
        return new Vec3(this.x + o.x, this.y + o.y, this.z + o.z);
    }

    public Vec3 add(double dx, double dy, double dz) {
        return new Vec3(this.x + dx, this.y + dy, this.z + dz);
    }

    public Vec3 sub(Vec3 o) {
        return new Vec3(this.x - o.x, this.y - o.y, this.z - o.z);
    }

    public Vec3 scale(double s) {
        return new Vec3(this.x * s, this.y * s, this.z * s);
    }

    public double dot(Vec3 o) {
        return this.x * o.x + this.y * o.y + this.z * o.z;
    }

    public Vec3 cross(Vec3 o) {
        return new Vec3(this.y * o.z - this.z * o.y, this.z * o.x - this.x * o.z, this.x * o.y - this.y * o.x);
    }

    public double length() {
        return Math.sqrt(dot(this));
    }

    public double horizontalLength() {
        return Math.sqrt(this.x * this.x + this.z * this.z);
    }

    public double distance(Vec3 o) {
        return sub(o).length();
    }

    public double horizontalDistance(Vec3 o) {
        return Math.hypot(this.x - o.x, this.z - o.z);
    }

    public Vec3 normalize() {
        double len = length();
        return len < 1e-9 ? ZERO : scale(1.0 / len);
    }

    public Vec3 lerp(Vec3 o, double t) {
        return new Vec3(this.x + (o.x - this.x) * t, this.y + (o.y - this.y) * t, this.z + (o.z - this.z) * t);
    }

    /**
     * Unit vector a Minecraft entity faces for the given yaw/pitch (degrees).
     * Yaw 0 faces +Z (south), 90 faces -X (west); negative pitch looks up.
     */
    public static Vec3 fromYawPitch(double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * cosPitch, -Math.sin(pitch), Math.cos(yaw) * cosPitch);
    }

    /** Minecraft yaw (degrees) that faces along this vector's horizontal component. */
    public double yawDegrees() {
        return Math.toDegrees(Math.atan2(-this.x, this.z));
    }

    /** Minecraft pitch (degrees) that faces along this vector (negative = up). */
    public double pitchDegrees() {
        return -Math.toDegrees(Math.atan2(this.y, horizontalLength()));
    }
}
