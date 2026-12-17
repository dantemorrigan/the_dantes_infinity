"""Run with Blender --factory-startup --python art/source/doctor_doom/blender_scene.py in a new session."""
from pathlib import Path
from math import radians
import sys
import traceback

import bpy
from mathutils import Vector, Matrix

repo = Path(__file__).resolve().parents[3]
sys.path[:0] = [str(Path(__file__).parent), str(repo / "build/python")]
import make_model as m
import make_animations as animation

log = repo / "build/live.log"
scene = bpy.context.scene
scene.render.fps = 30
scene.frame_start = 1
output = repo / "art/doctor_doom/Doctor_Doom.blend"


def assemble():
    m.build()
    m.texture()
    animation.clips()
    for clip in animation.CLIPS.values():
        animation.finish(clip)
    mat = bpy.data.materials.new("Latveria | Steel and velvet")
    mat.use_nodes = True
    graph = mat.node_tree
    tex = graph.nodes.new("ShaderNodeTexImage")
    tex.image = bpy.data.images.load(str(repo / m.TEXTURE))
    tex.image.pack()
    tex.interpolation = 'Closest'
    shader = graph.nodes.get("Principled BSDF")
    tex.location = (-320, 320)
    graph.links.new(tex.outputs["Color"], shader.inputs["Base Color"])
    graph.nodes.active = tex
    for area in bpy.context.screen.areas:
        if area.type == 'VIEW_3D':
            view = area.spaces.active
            view.overlay.show_overlays = False
            view.shading.type = 'SOLID'
            view.shading.color_type = 'TEXTURE'
            view.shading.light = 'FLAT'
            view.shading.show_cavity = True
            region = view.region_3d
            region.view_location = (0, 0, 20)
            region.view_distance = 56
            region.view_perspective = 'ORTHO'
            region.view_rotation = Vector((.24, 1, -.06)).to_track_quat('-Z','Y')
    rig = bpy.data.armatures.new("Latveria")
    actor = bpy.data.objects.new("Victor | Skeleton", rig)
    scene.collection.objects.link(actor)
    bpy.context.view_layer.objects.active = actor
    actor.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    for name, bone in m.BONES.items():
        joint = rig.edit_bones.new(name)
        joint.head = Vector(bone["pivot"])
        joint.tail = joint.head + Vector((0,1,0))
        if bone["parent"]:
            joint.parent = rig.edit_bones[bone["parent"]]
    bpy.ops.object.mode_set(mode='OBJECT')
    actor.select_set(False)
    actor.rotation_euler = Matrix(((-1,0,0),(0,0,1),(0,1,0))).to_euler()
    for name, b in m.BONES.items():
        if b["rot"]:
            joint = actor.pose.bones[name]
            joint.rotation_mode = 'XYZ'
            joint.rotation_euler = [radians(v) for v in b["rot"]]
    yield .4
    for c in sorted(m.CUBES, key=lambda c: c["o"][1]):
        verts, faces, coords = [], [], []

        for face in m.FACES:
            p, u, v, normal = map(Vector, m.face_frame(c,face))

            indices = []
            for point in (p,p+u,p+u+v,p+v):
                if point not in verts:
                    verts.append(point)
                indices.append(verts.index(point))
            x,y,w,h = c["uv"][face]
            uv = [(a/m.TEX, 1-b/m.TEX) for a,b in ((x,y),(x+w,y),(x+w,y+h),(x,y+h))]
            if u.cross(v).dot(normal) < 0:
                indices.reverse()
                uv.reverse()
            faces.append(indices)
            coords.extend(uv)
        mesh = bpy.data.meshes.new(c["name"])
        mesh.from_pydata(verts, [], faces)
        mesh.update()
        layer = mesh.uv_layers.new()
        for loop, coord in zip(layer.data, coords):
            loop.uv = coord
        obj = bpy.data.objects.new(c["name"], mesh)
        scene.collection.objects.link(obj)
        obj.parent = actor
        obj.modifiers.new("Joints", "ARMATURE").object = actor
        if c["name"] == "mantle":
            import bmesh
            bm = bmesh.new()
            bm.from_mesh(mesh)
            edges = [e for e in bm.edges if abs(e.verts[0].co.y-e.verts[1].co.y)>20]
            bmesh.ops.subdivide_edges(bm, edges=edges, cuts=12, use_grid_fill=True)
            bm.to_mesh(mesh)
            bm.free()
            for i,key in enumerate(("cape","cape_mid","cape_low")):
                group = obj.vertex_groups.new(name=key)
                for v in mesh.vertices:
                    t = max(0,min(2,(23-v.co.y)/9))
                    weight = max(0,1-abs(i-t))
                    if weight: group.add([v.index],weight,'REPLACE')
        else:
            obj.vertex_groups.new(name=c["bone"]).add(list(range(len(verts))),1,'REPLACE')
        mesh.materials.append(mat)
        yield .09
    frame = 1
    for name in ("intro","idle_menace","gauntlet_bolt","taunt","hover","walk","lightning_call"):
        c = animation.CLIPS[name]
        scene.timeline_markers.new(name, frame=frame)
        for pb in actor.pose.bones:
            if pb.name.startswith('bind_'): continue
            pb.rotation_mode = 'XYZ'
            for t,angles in c.rot.get(pb.name,{0:(0,0,0),c.length:(0,0,0)}).items():
                pb.rotation_euler = [-radians(v) for v in angles]
                pb.keyframe_insert("rotation_euler", frame=frame+t*30)
        root = actor.pose.bones["root"]
        for t,pos in c.pos.get("root",{0:(0,0,0),c.length:(0,0,0)}).items():
            root.location = (-pos[0],pos[1],pos[2])
            root.keyframe_insert("location",frame=frame+t*30)
        frame += round(c.length*30)+5
        yield .07
    scene.frame_end = frame-5
    scene.frame_set(105)
    bpy.ops.wm.save_as_mainfile(filepath=str(output))
    bpy.ops.screen.animation_play()


steps = assemble()


def advance():
    try:
        return next(steps)
    except StopIteration:
        log.write_text("Saved " + str(output))
    except Exception:
        log.write_text(traceback.format_exc())


bpy.app.timers.register(advance)
