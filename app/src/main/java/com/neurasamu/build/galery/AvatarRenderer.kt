package com.neurasamu.build.galery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.GLES20
import android.opengl.Matrix
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class AvatarRenderer {

    private val rootMat = FloatArray(16)
    private val torsoMat = FloatArray(16)
    private val headMat = FloatArray(16)
    private val jointMat = FloatArray(16)
    private val partMat = FloatArray(16)
    private val mvpMat = FloatArray(16)

    fun drawHumanoidAvatar(
        shader: LitShader,
        vpMatrix: FloatArray,
        unitPlane: GlMesh,
        unitBox: GlMesh,
        cylY: GlMesh,
        sphere: GlMesh,
        x: Float,
        z: Float,
        yawRad: Float,
        pitchRad: Float,
        walkPhase: Float,
        isSeated: Boolean,
        isMoving: Boolean,
        isHostPeer: Boolean,
        camX: Float,
        camZ: Float,
        nameplateTexId: Int
    ) {
        // Accent color: Host = Luxury Gold, Guest = Cyber Cyan
        val accR = if (isHostPeer) 0.90f else 0.05f
        val accG = if (isHostPeer) 0.72f else 0.90f
        val accB = if (isHostPeer) 0.36f else 1.00f

        // Natural skin, hair, jacket, pants & sneaker palette
        val skinR = 0.86f; val skinG = 0.69f; val skinB = 0.56f
        val hairR = 0.12f; val hairG = 0.13f; val hairB = 0.17f
        val coatR = if (isHostPeer) 0.16f else 0.12f
        val coatG = if (isHostPeer) 0.17f else 0.16f
        val coatB = if (isHostPeer) 0.24f else 0.26f
        val pantR = 0.11f; val pantG = 0.12f; val pantB = 0.16f
        val shoeR = 0.90f; val shoeG = 0.90f; val shoeB = 0.92f

        val yawDeg = Math.toDegrees(yawRad.toDouble()).toFloat()
        val pitchDeg = Math.toDegrees(pitchRad.toDouble()).toFloat().coerceIn(-45f, 45f)

        // When seated on the Cinema Sofa, torso faces the TV (0 deg) while the head turns freely!
        val bodyYawDeg = if (isSeated) 0f else yawDeg
        val headRelYawDeg = if (isSeated) normalizeDeg(yawDeg - bodyYawDeg).coerceIn(-72f, 72f) else 0f

        val stride = if (!isSeated && isMoving) sin(walkPhase) else 0f
        val bounce = if (!isSeated && isMoving) abs(sin(walkPhase)) * 0.035f else 0f
        val hipY = if (isSeated) 0.64f else (0.90f + bounce)

        // Root transform at avatar hips
        Matrix.setIdentityM(rootMat, 0)
        Matrix.translateM(rootMat, 0, x, hipY, z)
        Matrix.rotateM(rootMat, 0, bodyYawDeg, 0f, 1f, 0f)

        // 1. PELVIS (rounded anatomical hip block)
        drawScaled(sphere, shader, vpMatrix, rootMat, 0f, 0f, 0f, 0.35f, 0.19f, 0.23f, pantR, pantG, pantB, 0.04f, 0.25f)

        // 2. ARTICULATED LEGS (Thigh + Knee Sphere + Calf + Rounded Sneaker)
        val leftHipRotX: Float
        val rightHipRotX: Float
        val leftKneeRotX: Float
        val rightKneeRotX: Float
        if (isSeated) {
            // Seated logically: thighs forward on sofa cushion, calves down to rug!
            leftHipRotX = 86f
            rightHipRotX = 86f
            leftKneeRotX = -92f
            rightKneeRotX = -92f
        } else {
            leftHipRotX = stride * 30f
            rightHipRotX = -stride * 30f
            // Real knees only bend backward (-X)
            leftKneeRotX = -max(0f, -stride) * 28f
            rightKneeRotX = -max(0f, stride) * 28f
        }

        drawLeg(shader, vpMatrix, cylY, sphere, -0.105f, leftHipRotX, leftKneeRotX, pantR, pantG, pantB, shoeR, shoeG, shoeB, accR, accG, accB)
        drawLeg(shader, vpMatrix, cylY, sphere, 0.105f, rightHipRotX, rightKneeRotX, pantR, pantG, pantB, shoeR, shoeG, shoeB, accR, accG, accB)

        // 3. TORSO (slight relaxed recline when seated)
        System.arraycopy(rootMat, 0, torsoMat, 0, 16)
        if (isSeated) {
            Matrix.rotateM(torsoMat, 0, -7f, 1f, 0f, 0f)
        }
        // Tapered waist + athletic chest + collar + glowing jacket trim
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.14f, 0f, 0.29f, 0.22f, 0.20f, coatR * 0.92f, coatG * 0.92f, coatB * 0.95f, 0.05f, 0.30f)
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.34f, 0f, 0.37f, 0.28f, 0.23f, coatR, coatG, coatB, 0.06f, 0.38f)
        drawScaled(sphere, shader, vpMatrix, torsoMat, 0f, 0.45f, 0f, 0.38f, 0.15f, 0.23f, coatR, coatG, coatB, 0.06f, 0.38f)
        // Jacket center accent line & collar ring
        drawScaled(unitBox, shader, vpMatrix, torsoMat, 0f, 0.31f, -0.115f, 0.045f, 0.34f, 0.02f, accR, accG, accB, 0.72f, 0.8f)
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.50f, 0f, 0.17f, 0.06f, 0.17f, accR, accG, accB, 0.40f, 0.8f)

        // 4. ARTICULATED ARMS (Shoulder + Upper Arm + Elbow + Forearm + Hand)
        val lShoulderX: Float
        val rShoulderX: Float
        val lElbowX: Float
        val rElbowX: Float
        if (isSeated) {
            lShoulderX = 28f; rShoulderX = 28f
            lElbowX = 56f; rElbowX = 56f
        } else {
            lShoulderX = -stride * 24f; rShoulderX = stride * 24f
            lElbowX = 16f + max(0f, -stride) * 18f
            rElbowX = 16f + max(0f, stride) * 18f
        }
        drawArm(shader, vpMatrix, cylY, sphere, -0.225f, lShoulderX, lElbowX, if (isSeated) -8f else -7f, coatR, coatG, coatB, skinR, skinG, skinB, accR, accG, accB)
        drawArm(shader, vpMatrix, cylY, sphere, 0.225f, rShoulderX, rElbowX, if (isSeated) 8f else 7f, coatR, coatG, coatB, skinR, skinG, skinB, accR, accG, accB)

        // 5. NECK & EXPRESSIVE HEAD (tracks peer's real pitch & yaw!)
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.545f, 0f, 0.105f, 0.11f, 0.105f, skinR * 0.94f, skinG * 0.94f, skinB * 0.94f, 0.04f, 0.2f)

        System.arraycopy(torsoMat, 0, headMat, 0, 16)
        Matrix.translateM(headMat, 0, 0f, 0.68f, 0f)
        Matrix.rotateM(headMat, 0, headRelYawDeg, 0f, 1f, 0f)
        Matrix.rotateM(headMat, 0, pitchDeg, 1f, 0f, 0f)

        // Smooth human head oval
        drawScaled(sphere, shader, vpMatrix, headMat, 0f, 0f, 0f, 0.22f, 0.255f, 0.23f, skinR, skinG, skinB, 0.05f, 0.25f)
        // Styled hair crown slightly offset up & back
        drawScaled(sphere, shader, vpMatrix, headMat, 0f, 0.042f, 0.018f, 0.232f, 0.21f, 0.235f, hairR, hairG, hairB, 0.04f, 0.35f)
        // Sleek glowing eyes/visor on the front (-Z) face so gaze direction is unmistakable
        drawScaled(unitBox, shader, vpMatrix, headMat, 0f, 0.018f, -0.108f, 0.155f, 0.042f, 0.032f, 0.06f, 0.07f, 0.10f, 0.12f, 0.9f)
        drawScaled(sphere, shader, vpMatrix, headMat, -0.042f, 0.018f, -0.120f, 0.030f, 0.024f, 0.018f, accR, accG, accB, 0.95f, 0.9f)
        drawScaled(sphere, shader, vpMatrix, headMat, 0.042f, 0.018f, -0.120f, 0.030f, 0.024f, 0.018f, accR, accG, accB, 0.95f, 0.9f)

        // 6. FLOATING BILLBOARD NAMEPLATE ABOVE HEAD
        if (nameplateTexId != 0) {
            val tagY = if (isSeated) 1.62f else (1.98f + bounce)
            val toCamYaw = Math.toDegrees(atan2((camX - x).toDouble(), (camZ - z).toDouble())).toFloat()
            Matrix.setIdentityM(partMat, 0)
            Matrix.translateM(partMat, 0, x, tagY, z)
            Matrix.rotateM(partMat, 0, toCamYaw, 0f, 1f, 0f)
            Matrix.scaleM(partMat, 0, 0.78f, 0.22f, 1f)
            drawMeshRaw(unitPlane, shader, vpMatrix, partMat, 1f, 1f, 1f, 0f, 0f, nameplateTexId, unlit = true)
        }
    }

    private fun drawLeg(
        shader: LitShader,
        vp: FloatArray,
        cylY: GlMesh,
        sphere: GlMesh,
        hipX: Float,
        hipRotX: Float,
        kneeRotX: Float,
        pantR: Float, pantG: Float, pantB: Float,
        shoeR: Float, shoeG: Float, shoeB: Float,
        accR: Float, accG: Float, accB: Float
    ) {
        // Hip pivot
        System.arraycopy(rootMat, 0, jointMat, 0, 16)
        Matrix.translateM(jointMat, 0, hipX, -0.03f, 0f)
        Matrix.rotateM(jointMat, 0, hipRotX, 1f, 0f, 0f)

        // Thigh (0.41m down from hip)
        drawScaled(cylY, shader, vp, jointMat, 0f, -0.205f, 0f, 0.135f, 0.41f, 0.14f, pantR, pantG, pantB, 0.04f, 0.25f)
        // Knee joint sphere
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.41f, 0f, 0.125f, 0.125f, 0.125f, pantR * 1.08f, pantG * 1.08f, pantB * 1.08f, 0.04f, 0.25f)

        // Knee pivot
        Matrix.translateM(jointMat, 0, 0f, -0.41f, 0f)
        Matrix.rotateM(jointMat, 0, kneeRotX, 1f, 0f, 0f)

        // Lower leg / calf (0.39m down from knee)
        drawScaled(cylY, shader, vp, jointMat, 0f, -0.195f, 0f, 0.112f, 0.39f, 0.115f, pantR, pantG, pantB, 0.04f, 0.25f)
        // Sneaker / Shoe (rounded capsule facing forward -Z)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.405f, -0.042f, 0.118f, 0.095f, 0.23f, shoeR, shoeG, shoeB, 0.06f, 0.45f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.435f, -0.042f, 0.122f, 0.038f, 0.24f, accR, accG, accB, 0.45f, 0.7f)
    }

    private fun drawArm(
        shader: LitShader,
        vp: FloatArray,
        cylY: GlMesh,
        sphere: GlMesh,
        shoulderX: Float,
        shoulderRotX: Float,
        elbowRotX: Float,
        outwardRollZ: Float,
        coatR: Float, coatG: Float, coatB: Float,
        skinR: Float, skinG: Float, skinB: Float,
        accR: Float, accG: Float, accB: Float
    ) {
        System.arraycopy(torsoMat, 0, jointMat, 0, 16)
        Matrix.translateM(jointMat, 0, shoulderX, 0.44f, 0f)
        drawScaled(sphere, shader, vp, jointMat, 0f, 0f, 0f, 0.125f, 0.125f, 0.125f, coatR, coatG, coatB, 0.06f, 0.35f)

        Matrix.rotateM(jointMat, 0, shoulderRotX, 1f, 0f, 0f)
        Matrix.rotateM(jointMat, 0, outwardRollZ, 0f, 0f, 1f)

        // Upper arm sleeve
        drawScaled(cylY, shader, vp, jointMat, 0f, -0.145f, 0f, 0.096f, 0.29f, 0.096f, coatR, coatG, coatB, 0.05f, 0.35f)
        // Elbow joint
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.29f, 0f, 0.092f, 0.092f, 0.092f, coatR * 1.06f, coatG * 1.06f, coatB * 1.06f, 0.05f, 0.35f)

        // Elbow pivot
        Matrix.translateM(jointMat, 0, 0f, -0.29f, 0f)
        Matrix.rotateM(jointMat, 0, elbowRotX, 1f, 0f, 0f)

        // Forearm + glowing cuff + hand
        drawScaled(cylY, shader, vp, jointMat, 0f, -0.125f, 0f, 0.084f, 0.25f, 0.084f, coatR * 0.95f, coatG * 0.95f, coatB * 0.98f, 0.05f, 0.35f)
        drawScaled(cylY, shader, vp, jointMat, 0f, -0.245f, 0f, 0.090f, 0.025f, 0.090f, accR, accG, accB, 0.65f, 0.8f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.285f, 0f, 0.082f, 0.088f, 0.082f, skinR, skinG, skinB, 0.04f, 0.25f)
    }

    private fun drawScaled(
        mesh: GlMesh,
        shader: LitShader,
        vp: FloatArray,
        parent: FloatArray,
        lx: Float, ly: Float, lz: Float,
        sx: Float, sy: Float, sz: Float,
        r: Float, g: Float, b: Float,
        em: Float, spec: Float
    ) {
        System.arraycopy(parent, 0, partMat, 0, 16)
        Matrix.translateM(partMat, 0, lx, ly, lz)
        Matrix.scaleM(partMat, 0, sx, sy, sz)
        drawMeshRaw(mesh, shader, vp, partMat, r, g, b, em, spec, 0, false)
    }

    private fun drawMeshRaw(
        mesh: GlMesh,
        shader: LitShader,
        vp: FloatArray,
        model: FloatArray,
        r: Float, g: Float, b: Float,
        em: Float, spec: Float,
        texId: Int,
        unlit: Boolean
    ) {
        Matrix.multiplyMM(mvpMat, 0, vp, 0, model, 0)
        GLES20.glUniformMatrix4fv(shader.uModel, 1, false, model, 0)
        GLES20.glUniformMatrix4fv(shader.uMvp, 1, false, mvpMat, 0)
        GLES20.glUniform4f(shader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(shader.uEmissive, em)
        GLES20.glUniform1f(shader.uSpecular, spec)
        GLES20.glUniform1f(shader.uUnlit, if (unlit) 1f else 0f)
        if (texId != 0) {
            GLES20.glUniform1f(shader.uUseTexture, 1f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glUniform1i(shader.uTexture, 0)
        } else {
            GLES20.glUniform1f(shader.uUseTexture, 0f)
        }
        mesh.drawLit(shader)
    }

    private fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun createNameplateBitmap(name: String, isHostPeer: Boolean): Bitmap {
        val w = 384
        val h = 108
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val accent = if (isHostPeer) 0xFFD8AB5C.toInt() else 0xFF00E5FF.toInt()

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE20E101A.toInt() }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        val rect = RectF(6f, 6f, w - 6f, h - 6f)
        c.drawRoundRect(rect, 28f, 28f, bg)
        c.drawRoundRect(rect, 28f, 28f, stroke)

        val roleTag = if (isHostPeer) "HOST" else "GUEST"
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 42f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(name.take(14), w * 0.5f, 54f, txt)

        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 24f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(roleTag, w * 0.5f, 88f, sub)
        return bmp
    }
}
