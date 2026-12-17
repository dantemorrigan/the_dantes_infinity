package com.dantemorrigan.gauntlet.client.boss;

import com.dantemorrigan.gauntlet.InfinityGauntlet;
import com.dantemorrigan.gauntlet.client.fx.VfxPresets;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A Bedrock geometry file (format 1.12, per-face UV) from the Thanos pack, drawn with our own quads.
 *
 * <p>Space: the pack's native Blockbench space, which is also Java's entity space after the usual (-1,-1,1) flip:
 * Y up, the model faces -Z, its right hand is +X, 16 units per block, origin at the feet. Bone rotations follow the
 * Bedrock convention (all three axes counter to the right-hand rule here), applied Z·Y·X about the pivot.
 */
public final class GeoModel {
	public static final class Cube {
		final float x0, y0, z0, x1, y1, z1;
		/** north, south, east, west, up, down: u0, v0, u1, v1 (0..1), or null if the face is absent. */
		final float[][] uv = new float[6][];
		boolean flexibleCape;
		/** Stable per-cube value 0..1 (dust order and such). */
		public final float seed;
		public final float centerY;

		Cube(float x0, float y0, float z0, float x1, float y1, float z1, float seed) {
			this.x0 = x0; this.y0 = y0; this.z0 = z0; this.x1 = x1; this.y1 = y1; this.z1 = z1;
			this.seed = seed;
			this.centerY = (y0 + y1) * 0.5f;
		}

		public Vector3f center() {
			return new Vector3f((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, (z0 + z1) * 0.5f);
		}
	}

	public static final class Bone {
		public final String name;
		public final Bone parent;
		public final float px, py, pz;
		final List<Cube> cubes = new ArrayList<>();
		float[] rotation;
		final List<Bone> children = new ArrayList<>();

		Bone(String name, Bone parent, float px, float py, float pz) {
			this.name = name; this.parent = parent; this.px = px; this.py = py; this.pz = pz;
		}

		public List<Cube> cubes() { return cubes; }
	}

	/** Per-bone animated transform: rotation in degrees (Bedrock sign), offset in model units. */
	public static final class BonePose {
		public float rx, ry, rz, ox, oy, oz;
		public boolean hidden;

		public void reset() { rx = ry = rz = ox = oy = oz = 0; hidden = false; }

		public BonePose add(float[] rot, float[] pos) {
			if (rot != null) { rx += rot[0]; ry += rot[1]; rz += rot[2]; }
			if (pos != null) { ox += pos[0]; oy += pos[1]; oz += pos[2]; }
			return this;
		}
	}

	/** Called per cube: return the vertex color (ARGB) or 0 to skip the cube. */
	public interface CubeTint {
		int color(Bone bone, Cube cube);
	}

	public final int texW, texH;
	private final List<Bone> roots = new ArrayList<>();
	private final Map<String, Bone> bones = new HashMap<>();
	private final List<Bone> order = new ArrayList<>();

	private GeoModel(int texW, int texH) {
		this.texW = texW;
		this.texH = texH;
	}

	public Bone bone(String name) { return bones.get(name); }

	public List<Bone> bones() { return order; }

	public static GeoModel load(String file) {
		return load(InfinityGauntlet.id("thanos/" + file));
	}

	public static GeoModel load(Identifier file) {
		JsonObject root = VfxPresets.readJson(file);
		if (root == null) {
			InfinityGauntlet.LOGGER.warn("Missing entity model {}", file);
			return new GeoModel(256, 256);
		}
		JsonObject geo = root.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
		JsonObject desc = geo.getAsJsonObject("description");
		GeoModel model = new GeoModel(desc.get("texture_width").getAsInt(), desc.get("texture_height").getAsInt());
		int cubeIndex = 0;
		for (JsonElement e : geo.getAsJsonArray("bones")) {
			JsonObject b = e.getAsJsonObject();
			String name = b.get("name").getAsString();
			Bone parent = b.has("parent") ? model.bones.get(b.get("parent").getAsString()) : null;
			float[] pivot = b.has("pivot") ? vec(b.getAsJsonArray("pivot")) : new float[3];
			Bone bone = new Bone(name, parent, pivot[0], pivot[1], pivot[2]);
			if (b.has("bind_rotation")) bone.rotation = vec(b.getAsJsonArray("bind_rotation"));
			model.bones.put(name, bone);
			model.order.add(bone);
			if (parent != null) parent.children.add(bone);
			else model.roots.add(bone);
			if (!b.has("cubes")) continue;
			for (JsonElement ce : b.getAsJsonArray("cubes")) {
				JsonObject c = ce.getAsJsonObject();
				float[] o = vec(c.getAsJsonArray("origin")), s = vec(c.getAsJsonArray("size"));
				float inflate = c.has("inflate") ? c.get("inflate").getAsFloat() : 0;
				float seed = (float) (((cubeIndex++ * 0x9E3779B9L) >>> 8) & 0xFFFF) / 65535f;
				Cube cube = new Cube(o[0] - inflate, o[1] - inflate, o[2] - inflate,
						o[0] + s[0] + inflate, o[1] + s[1] + inflate, o[2] + s[2] + inflate, seed);
				JsonObject uv = c.has("uv") && c.get("uv").isJsonObject() ? c.getAsJsonObject("uv") : null;
				String[] names = {"north", "south", "east", "west", "up", "down"};
				for (int f = 0; f < 6; f++) {
					if (uv == null || !uv.has(names[f])) continue;
					JsonObject face = uv.getAsJsonObject(names[f]);
					float[] u = vec(face.getAsJsonArray("uv")), size = vec(face.getAsJsonArray("uv_size"));
					cube.uv[f] = new float[]{u[0] / model.texW, u[1] / model.texH, (u[0] + size[0]) / model.texW, (u[1] + size[1]) / model.texH};
				}
				cube.flexibleCape = c.has("flexible_cape") && c.get("flexible_cape").getAsBoolean();
				bone.cubes.add(cube);
			}
		}
		return model;
	}

	private static float[] vec(JsonArray a) {
		float[] out = new float[a.size()];
		for (int i = 0; i < out.length; i++) out[i] = a.get(i).getAsFloat();
		return out;
	}

	// ------------------------------------------------------------------ transforms

	/** Applies this bone's transform (relative to its parent) to the pose. */
	public static void applyBone(PoseStack pose, Bone bone, BonePose p) {
		float s = 1f / 16f;
		if (p != null && (p.ox != 0 || p.oy != 0 || p.oz != 0)) pose.translate(-p.ox * s, p.oy * s, p.oz * s);
		pose.translate(bone.px * s, bone.py * s, bone.pz * s);
		float rx = (p == null ? 0 : p.rx) + (bone.rotation == null ? 0 : bone.rotation[0]);
		float ry = (p == null ? 0 : p.ry) + (bone.rotation == null ? 0 : bone.rotation[1]);
		float rz = (p == null ? 0 : p.rz) + (bone.rotation == null ? 0 : bone.rotation[2]);
		if (rz != 0) pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-rz));
		if (ry != 0) pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-ry));
		if (rx != 0) pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-rx));
		pose.translate(-bone.px * s, -bone.py * s, -bone.pz * s);
	}

	/** Moves the pose into the bone's space (all parents included), e.g. to attach the sword to its socket. */
	public void transformTo(PoseStack pose, String boneName, Map<String, BonePose> poses) {
		Bone bone = bones.get(boneName);
		if (bone == null) return;
		List<Bone> chain = new ArrayList<>();
		for (Bone b = bone; b != null; b = b.parent) chain.add(0, b);
		for (Bone b : chain) applyBone(pose, b, poses == null ? null : poses.get(b.name));
	}

	/** World-space (pose-space) point of a bone's pivot after animation. */
	public Vector3f pivotOf(String boneName, Map<String, BonePose> poses, PoseStack base) {
		Bone bone = bones.get(boneName);
		if (bone == null) return new Vector3f();
		base.pushPose();
		transformTo(base, boneName, poses);
		Vector3f out = base.last().pose().transformPosition(new Vector3f(bone.px / 16f, bone.py / 16f, bone.pz / 16f));
		base.popPose();
		return out;
	}

	// ------------------------------------------------------------------ drawing


    /** Deterministic cube debris; called only for the Tribunal's victory sequence. */
    public void renderFragments(PoseStack pose,VertexConsumer out,Map<String,BonePose> poses,int light,int overlay,CubeTint tint,float age) {
        for(Bone bone:bones.values()) {
            pose.pushPose();transformTo(pose,bone.name,poses);
            for(Cube c:bone.cubes) {
                int color=tint.color(bone,c);if(color==0)continue;
                float t=Math.max(0,age-10-c.seed*14)/55f;
                var center=c.center().mul(1f/16);
                var direction=new Vector3f(center.x,center.y-2.3f,center.z);
                if(direction.lengthSquared()<.01)direction.set(0,0,-1);
                direction.normalize().mul(t*t*2.8f);
                pose.pushPose();pose.translate(center.x+direction.x,center.y+direction.y,center.z+direction.z);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(t*(80+c.seed*150)));
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(t*(40+c.seed*100)));
                float scale=Math.max(.03f,1-t*.65f);pose.scale(scale,scale,scale);pose.translate(-center.x,-center.y,-center.z);
                cube(out,pose.last(),c,color,light,overlay,null);pose.popPose();
            }
            pose.popPose();
        }
    }

    public record Clip(float nx,float ny,float nz,float offset) {
        float distance(Vector3f p){return p.x*nx+p.y*ny+p.z*nz-offset;}
    }
    public void render(PoseStack pose,VertexConsumer out,Map<String,BonePose> poses,int light,int overlay,CubeTint tint) {
        renderClipped(pose,out,poses,light,overlay,tint,null);
    }
    public void renderClipped(PoseStack pose,VertexConsumer out,Map<String,BonePose> poses,int light,int overlay,CubeTint tint,Clip clip) {
        for(Bone root:roots)renderBone(pose,out,root,poses,light,overlay,tint,clip);
    }

	private void renderBone(PoseStack pose, VertexConsumer out, Bone bone, Map<String, BonePose> poses, int light, int overlay, CubeTint tint, Clip clip) {
		BonePose p = poses == null ? null : poses.get(bone.name);
		if (p != null && p.hidden) return;
		pose.pushPose();
		applyBone(pose, bone, p);
		PoseStack.Pose last = pose.last();
		for (Cube c : bone.cubes) {
			int color = tint == null ? -1 : tint.color(bone, c);
			if (color == 0) continue;
			if (c.flexibleCape && clip == null && poses != null && bones.containsKey("cape_low")) {
				cape(pose, out, poses, c, color, light, overlay);
			} else {
				cube(out, last, c, color, light, overlay, clip);
			}
		}
		for (Bone child : bone.children) renderBone(pose, out, child, poses, light, overlay, tint, clip);
		pose.popPose();
	}

	// One closed, UV-continuous mantle. Each ring is shared by the bands on either side.
	// The 13 bands and linear weights match blender_scene.py in model units.
	private void cape(PoseStack stack, VertexConsumer out, Map<String, BonePose> poses,
			Cube c, int color, int light, int overlay) {
		Matrix4f top = new Matrix4f(stack.last().pose());
		stack.pushPose();
		applyBone(stack, bones.get("cape_mid"), poses.get("cape_mid"));
		Matrix4f mid = new Matrix4f(stack.last().pose());
		applyBone(stack, bones.get("cape_low"), poses.get("cape_low"));
		Matrix4f low = new Matrix4f(stack.last().pose());
		stack.popPose();
		Matrix4f upper = top, lower = new Matrix4f();
		Vector3f pos = new Vector3f(), normal = new Vector3f();
		for (int row = 0; row <= 13; row++) {
			float f = row / 13f;
			float y = c.y1 + (c.y0 - c.y1) * f;
			float t = Math.clamp((23 - y) / 9f, 0f, 2f);
			if (t < 1) top.lerp(mid, t, lower);
			else mid.lerp(low, t - 1, lower);
			for (int face = 0; face < 6; face++) {
				float[] uv = c.uv[face];
				boolean cap = face >= 4;
				if (uv == null || (cap ? row != (face == 4 ? 0 : 13) : row == 0)) continue;
				for (int k = 0; k < 4; k++) {
					boolean bottom = k < 2, right = k == 1 || k == 2;
					Matrix4f matrix = bottom || cap ? lower : upper;
					float x = switch (face) {
						case 0 -> right ? c.x0 : c.x1;
						case 2 -> c.x1;
						case 3 -> c.x0;
						default -> right ? c.x1 : c.x0;
					};
					float z = switch (face) {
						case 0 -> c.z0;
						case 1 -> c.z1;
						case 2 -> right ? c.z0 : c.z1;
						case 3 -> right ? c.z1 : c.z0;
						default -> bottom == (face == 4) ? c.z1 : c.z0;
					};
					float v = cap ? (bottom ? 1 : 0) : (bottom ? f : (row - 1) / 13f);
					float py = cap ? y : c.y1 + (c.y0 - c.y1) * v;
					matrix.transformPosition(x/16, py/16, z/16, pos);
					matrix.transformDirection(face == 2 ? 1 : face == 3 ? -1 : 0,
							face == 4 ? 1 : face == 5 ? -1 : 0, face == 0 ? -1 : face == 1 ? 1 : 0, normal).normalize();
					out.addVertex(pos.x, pos.y, pos.z).setColor(color)
							.setUv(uv[right ? 2 : 0], uv[1] + (uv[3] - uv[1]) * v)
							.setOverlay(overlay).setLight(light).setNormal(normal.x, normal.y, normal.z);
				}
			}
			upper = new Matrix4f(lower);
		}
	}

	private static void cube(VertexConsumer out, PoseStack.Pose pose, Cube c, int color, int light, int overlay, Clip clip) {
		float s = 1f / 16f;
		float x0 = c.x0 * s, y0 = c.y0 * s, z0 = c.z0 * s, x1 = c.x1 * s, y1 = c.y1 * s, z1 = c.z1 * s;
		Matrix4f m = pose.pose();
		// Corners per face in the order TL, TR, BR, BL as seen from outside; emitted BL, BR, TR, TL (counter-clockwise).
		face(out, pose, m, clip, c.uv[0], color, light, overlay, 0, 0, -1, x1, y1, z0, x0, y1, z0, x0, y0, z0, x1, y0, z0);
		face(out, pose, m, clip, c.uv[1], color, light, overlay, 0, 0, 1, x0, y1, z1, x1, y1, z1, x1, y0, z1, x0, y0, z1);
		face(out, pose, m, clip, c.uv[2], color, light, overlay, 1, 0, 0, x1, y1, z1, x1, y1, z0, x1, y0, z0, x1, y0, z1);
		face(out, pose, m, clip, c.uv[3], color, light, overlay, -1, 0, 0, x0, y1, z0, x0, y1, z1, x0, y0, z1, x0, y0, z0);
		face(out, pose, m, clip, c.uv[4], color, light, overlay, 0, 1, 0, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1);
		face(out, pose, m, clip, c.uv[5], color, light, overlay, 0, -1, 0, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0);
	}

    private record Corner(Vector3f p,float u,float v) {
        Corner mix(Corner other,float t){return new Corner(new Vector3f(p).lerp(other.p,t),u+(other.u-u)*t,v+(other.v-v)*t);}
    }
	private static void face(VertexConsumer out, PoseStack.Pose pose, Matrix4f m, Clip clip, float[] uv, int color, int light, int overlay,
			float nx, float ny, float nz,
			float tlx, float tly, float tlz, float trx, float try_, float trz, float brx, float bry, float brz, float blx, float bly, float blz) {
		if (uv == null) return;

        if(clip!=null) {
            var polygon=new ArrayList<Corner>();
            polygon.add(new Corner(m.transformPosition(new Vector3f(blx,bly,blz)),uv[0],uv[3]));
            polygon.add(new Corner(m.transformPosition(new Vector3f(brx,bry,brz)),uv[2],uv[3]));
            polygon.add(new Corner(m.transformPosition(new Vector3f(trx,try_,trz)),uv[2],uv[1]));
            polygon.add(new Corner(m.transformPosition(new Vector3f(tlx,tly,tlz)),uv[0],uv[1]));
            var visible=new ArrayList<Corner>();Corner previous=polygon.getLast();float dp=clip.distance(previous.p);
            for(Corner current:polygon) {
                float dc=clip.distance(current.p);
                if((dp<=0)!=(dc<=0))visible.add(previous.mix(current,dp/(dp-dc)));
                if(dc<=0)visible.add(current);previous=current;dp=dc;
            }
            for(int i=1;i+1<visible.size();i++) {
                Corner[] triangle={visible.getFirst(),visible.get(i),visible.get(i+1),visible.get(i+1)};
                for(Corner v:triangle) out.addVertex(v.p.x,v.p.y,v.p.z).setColor(color).setUv(v.u,v.v).setOverlay(overlay).setLight(light).setNormal(pose,nx,ny,nz);
            }
            return;
        }
		out.addVertex(m, blx, bly, blz).setColor(color).setUv(uv[0], uv[3]).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
		out.addVertex(m, brx, bry, brz).setColor(color).setUv(uv[2], uv[3]).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
		out.addVertex(m, trx, try_, trz).setColor(color).setUv(uv[2], uv[1]).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
		out.addVertex(m, tlx, tly, tlz).setColor(color).setUv(uv[0], uv[1]).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
	}
}
