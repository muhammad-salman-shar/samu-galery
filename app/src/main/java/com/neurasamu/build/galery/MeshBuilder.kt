package com.neurasamu.build.galery

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GlMesh(vertices: FloatArray, indices: ShortArray) {
    private val vbo = IntArray(1)
    private val ibo = IntArray(1)
    val indexCount = indices.size

    init {
        val vBuf = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(vertices)
        vBuf.position(0)

        val iBuf = ByteBuffer.allocateDirect(indices.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .put(indices)
        iBuf.position(0)

        GLES20.glGenBuffers(1, vbo, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.size * 4, vBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glGenBuffers(1, ibo, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo[0])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, iBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    fun drawLit(shader: LitShader) {
        val stride = 8 * 4
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo[0])

        GLES20.glEnableVertexAttribArray(shader.aPos)
        GLES20.glVertexAttribPointer(shader.aPos, 3, GLES20.GL_FLOAT, false, stride, 0)

        GLES20.glEnableVertexAttribArray(shader.aNormal)
        GLES20.glVertexAttribPointer(shader.aNormal, 3, GLES20.GL_FLOAT, false, stride, 3 * 4)

        GLES20.glEnableVertexAttribArray(shader.aUv)
        GLES20.glVertexAttribPointer(shader.aUv, 2, GLES20.GL_FLOAT, false, stride, 6 * 4)

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0)

        GLES20.glDisableVertexAttribArray(shader.aPos)
        GLES20.glDisableVertexAttribArray(shader.aNormal)
        GLES20.glDisableVertexAttribArray(shader.aUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    fun drawVideo(shader: VideoOesShader) {
        val stride = 8 * 4
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo[0])

        GLES20.glEnableVertexAttribArray(shader.aPos)
        GLES20.glVertexAttribPointer(shader.aPos, 3, GLES20.GL_FLOAT, false, stride, 0)

        GLES20.glEnableVertexAttribArray(shader.aUv)
        GLES20.glVertexAttribPointer(shader.aUv, 2, GLES20.GL_FLOAT, false, stride, 6 * 4)

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0)

        GLES20.glDisableVertexAttribArray(shader.aPos)
        GLES20.glDisableVertexAttribArray(shader.aUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    fun dispose() {
        GLES20.glDeleteBuffers(1, vbo, 0)
        GLES20.glDeleteBuffers(1, ibo, 0)
    }
}

object MeshBuilder {

    fun createUnitPlane(): GlMesh {
        val v = floatArrayOf(
            -0.5f, -0.5f, 0f,  0f, 0f, 1f,  0f, 1f,
             0.5f, -0.5f, 0f,  0f, 0f, 1f,  1f, 1f,
             0.5f,  0.5f, 0f,  0f, 0f, 1f,  1f, 0f,
            -0.5f,  0.5f, 0f,  0f, 0f, 1f,  0f, 0f
        )
        val i = shortArrayOf(0, 1, 2, 0, 2, 3)
        return GlMesh(v, i)
    }

    fun createUnitBox(): GlMesh {
        val v = floatArrayOf(
            -0.5f, -0.5f,  0.5f,  0f, 0f, 1f,  0f, 1f,
             0.5f, -0.5f,  0.5f,  0f, 0f, 1f,  1f, 1f,
             0.5f,  0.5f,  0.5f,  0f, 0f, 1f,  1f, 0f,
            -0.5f,  0.5f,  0.5f,  0f, 0f, 1f,  0f, 0f,

             0.5f, -0.5f, -0.5f,  0f, 0f, -1f, 0f, 1f,
            -0.5f, -0.5f, -0.5f,  0f, 0f, -1f, 1f, 1f,
            -0.5f,  0.5f, -0.5f,  0f, 0f, -1f, 1f, 0f,
             0.5f,  0.5f, -0.5f,  0f, 0f, -1f, 0f, 0f,

            -0.5f, -0.5f, -0.5f, -1f, 0f, 0f,  0f, 1f,
            -0.5f, -0.5f,  0.5f, -1f, 0f, 0f,  1f, 1f,
            -0.5f,  0.5f,  0.5f, -1f, 0f, 0f,  1f, 0f,
            -0.5f,  0.5f, -0.5f, -1f, 0f, 0f,  0f, 0f,

             0.5f, -0.5f,  0.5f,  1f, 0f, 0f,  0f, 1f,
             0.5f, -0.5f, -0.5f,  1f, 0f, 0f,  1f, 1f,
             0.5f,  0.5f, -0.5f,  1f, 0f, 0f,  1f, 0f,
             0.5f,  0.5f,  0.5f,  1f, 0f, 0f,  0f, 0f,

            -0.5f,  0.5f,  0.5f,  0f, 1f, 0f,  0f, 1f,
             0.5f,  0.5f,  0.5f,  0f, 1f, 0f,  1f, 1f,
             0.5f,  0.5f, -0.5f,  0f, 1f, 0f,  1f, 0f,
            -0.5f,  0.5f, -0.5f,  0f, 1f, 0f,  0f, 0f,

            -0.5f, -0.5f, -0.5f,  0f, -1f, 0f, 0f, 1f,
             0.5f, -0.5f, -0.5f,  0f, -1f, 0f, 1f, 1f,
             0.5f, -0.5f,  0.5f,  0f, -1f, 0f, 1f, 0f,
            -0.5f, -0.5f,  0.5f,  0f, -1f, 0f, 0f, 0f
        )
        val idx = ShortArray(36)
        for (f in 0 until 6) {
            val base = (f * 4).toShort()
            val o = f * 6
            idx[o] = base
            idx[o + 1] = (base + 1).toShort()
            idx[o + 2] = (base + 2).toShort()
            idx[o + 3] = base
            idx[o + 4] = (base + 2).toShort()
            idx[o + 5] = (base + 3).toShort()
        }
        return GlMesh(v, idx)
    }

    fun createUnitCylinderZ(segments: Int = 24): GlMesh {
        val verts = ArrayList<Float>()
        val inds = ArrayList<Short>()
        fun addVert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Short {
            val idx = (verts.size / 8).toShort()
            verts.add(x); verts.add(y); verts.add(z)
            verts.add(nx); verts.add(ny); verts.add(nz)
            verts.add(u); verts.add(v)
            return idx
        }

        val sideStart = (verts.size / 8)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cy = sin(a)
            val u = i.toFloat() / segments
            addVert(0.5f * cx, 0.5f * cy, 0.5f, cx, cy, 0f, u, 0f)
            addVert(0.5f * cx, 0.5f * cy, -0.5f, cx, cy, 0f, u, 1f)
        }
        for (i in 0 until segments) {
            val p0 = (sideStart + i * 2).toShort()
            val p1 = (sideStart + i * 2 + 1).toShort()
            val p2 = (sideStart + (i + 1) * 2).toShort()
            val p3 = (sideStart + (i + 1) * 2 + 1).toShort()
            inds.add(p0); inds.add(p1); inds.add(p2)
            inds.add(p2); inds.add(p1); inds.add(p3)
        }

        val frontCenter = addVert(0f, 0f, 0.5f, 0f, 0f, 1f, 0.5f, 0.5f)
        val frontRimStart = (verts.size / 8)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cy = sin(a)
            addVert(0.5f * cx, 0.5f * cy, 0.5f, 0f, 0f, 1f, 0.5f + 0.5f * cx, 0.5f - 0.5f * cy)
        }
        for (i in 0 until segments) {
            inds.add(frontCenter); inds.add((frontRimStart + i).toShort()); inds.add((frontRimStart + i + 1).toShort())
        }

        val backCenter = addVert(0f, 0f, -0.5f, 0f, 0f, -1f, 0.5f, 0.5f)
        val backRimStart = (verts.size / 8)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cy = sin(a)
            addVert(0.5f * cx, 0.5f * cy, -0.5f, 0f, 0f, -1f, 0.5f + 0.5f * cx, 0.5f - 0.5f * cy)
        }
        for (i in 0 until segments) {
            inds.add(backCenter); inds.add((backRimStart + i + 1).toShort()); inds.add((backRimStart + i).toShort())
        }

        return GlMesh(verts.toFloatArray(), inds.toShortArray())
    }

    fun createUnitCylinderY(segments: Int = 20): GlMesh {
        val verts = ArrayList<Float>()
        val inds = ArrayList<Short>()
        fun addVert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Short {
            val idx = (verts.size / 8).toShort()
            verts.add(x); verts.add(y); verts.add(z)
            verts.add(nx); verts.add(ny); verts.add(nz)
            verts.add(u); verts.add(v)
            return idx
        }

        val sideStart = (verts.size / 8)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cz = sin(a)
            val u = i.toFloat() / segments
            addVert(0.5f * cx, 0.5f, 0.5f * cz, cx, 0f, cz, u, 0f)
            addVert(0.5f * cx, -0.5f, 0.5f * cz, cx, 0f, cz, u, 1f)
        }
        for (i in 0 until segments) {
            val p0 = (sideStart + i * 2).toShort()
            val p1 = (sideStart + i * 2 + 1).toShort()
            val p2 = (sideStart + (i + 1) * 2).toShort()
            val p3 = (sideStart + (i + 1) * 2 + 1).toShort()
            inds.add(p0); inds.add(p2); inds.add(p1)
            inds.add(p2); inds.add(p3); inds.add(p1)
        }

        val topCenter = addVert(0f, 0.5f, 0f, 0f, 1f, 0f, 0.5f, 0.5f)
        val topRimStart = (verts.size / 8)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cz = sin(a)
            addVert(0.5f * cx, 0.5f, 0.5f * cz, 0f, 1f, 0f, 0.5f + 0.5f * cx, 0.5f + 0.5f * cz)
        }
        for (i in 0 until segments) {
            inds.add(topCenter); inds.add((topRimStart + i + 1).toShort()); inds.add((topRimStart + i).toShort())
        }

        val botCenter = addVert(0f, -0.5f, 0f, 0f, -1f, 0f, 0.5f, 0.5f)
        val botRimStart = (verts.size / 8)
        for (i in 0..segments) {
            val a = (2.0 * PI * i / segments).toFloat()
            val cx = cos(a); val cz = sin(a)
            addVert(0.5f * cx, -0.5f, 0.5f * cz, 0f, -1f, 0f, 0.5f + 0.5f * cx, 0.5f + 0.5f * cz)
        }
        for (i in 0 until segments) {
            inds.add(botCenter); inds.add((botRimStart + i).toShort()); inds.add((botRimStart + i + 1).toShort())
        }

        return GlMesh(verts.toFloatArray(), inds.toShortArray())
    }

    // Smooth 3D sphere (diameter 1.0) — used for Disco Ball & round wall bulbs
    fun createUnitSphere(stacks: Int = 12, slices: Int = 20): GlMesh {
        val verts = ArrayList<Float>()
        val inds = ArrayList<Short>()
        for (st in 0..stacks) {
            val phi = (PI * st / stacks).toFloat()
            val y = cos(phi)
            val r = sin(phi)
            for (sl in 0..slices) {
                val theta = (2.0 * PI * sl / slices).toFloat()
                val x = r * cos(theta)
                val z = r * sin(theta)
                verts.add(0.5f * x); verts.add(0.5f * y); verts.add(0.5f * z)
                verts.add(x); verts.add(y); verts.add(z)
                verts.add(sl.toFloat() / slices); verts.add(st.toFloat() / stacks)
            }
        }
        val ring = slices + 1
        for (st in 0 until stacks) {
            for (sl in 0 until slices) {
                val p0 = (st * ring + sl).toShort()
                val p1 = ((st + 1) * ring + sl).toShort()
                val p2 = (st * ring + sl + 1).toShort()
                val p3 = ((st + 1) * ring + sl + 1).toShort()
                inds.add(p0); inds.add(p1); inds.add(p2)
                inds.add(p2); inds.add(p1); inds.add(p3)
            }
        }
        return GlMesh(verts.toFloatArray(), inds.toShortArray())
    }
}
