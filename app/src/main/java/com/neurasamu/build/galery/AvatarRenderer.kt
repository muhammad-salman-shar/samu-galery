package com.neurasamu.build.galery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.GLES20
import android.opengl.Matrix
import kotlin.math.abs
import kotlin.math.atan2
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
        nameplateTexId: Int,
        chatBubbleTexId: Int = 0,
        profile: AvatarCustomization = AvatarCustomization(),
        emote: AvatarEmote = AvatarEmote.NONE,
        emoteTimeSec: Float = 0f,
        baseY: Float = 0f
    ) {
        val sk = AvatarCustomization.rgbFloats(profile.skinColor)
        val hr = AvatarCustomization.rgbFloats(profile.hairColor)
        val jk = AvatarCustomization.rgbFloats(profile.jacketColor)
        val pt = AvatarCustomization.rgbFloats(profile.pantsColor)
        val ac = AvatarCustomization.rgbFloats(profile.accentColor)

        val skinR = sk[0]; val skinG = sk[1]; val skinB = sk[2]
        val hairR = hr[0]; val hairG = hr[1]; val hairB = hr[2]
        val coatR = jk[0]; val coatG = jk[1]; val coatB = jk[2]
        val pantR = pt[0]; val pantG = pt[1]; val pantB = pt[2]
        val accR = ac[0]; val accG = ac[1]; val accB = ac[2]

        val shirtR = 0.90f; val shirtG = 0.90f; val shirtB = 0.93f
        val shoeR = 0.92f; val shoeG = 0.92f; val shoeB = 0.95f

        val yawDeg = Math.toDegrees(yawRad.toDouble()).toFloat()
        val pitchDeg = Math.toDegrees(pitchRad.toDouble()).toFloat().coerceIn(-42f, 42f)

        val stride = if (!isSeated && isMoving) sin(walkPhase) else 0f
        var bounce = if (!isSeated && isMoving) abs(sin(walkPhase)) * 0.032f else 0f
        var torsoRollZ = 0f
        var headTiltZ = 0f

        // Compute expressive joint targets for Emotes + Walk + Sit
        var leftHipRotX: Float
        var rightHipRotX: Float
        var leftKneeRotX: Float
        var rightKneeRotX: Float
        var lShoulderX: Float
        var rShoulderX: Float
        var lElbowX: Float
        var rElbowX: Float
        var lRollZ = if (isSeated) -6f else -5f
        var rRollZ = if (isSeated) 6f else 5f

        if (isSeated) {
            leftHipRotX = 86f; rightHipRotX = 86f
            leftKneeRotX = -92f; rightKneeRotX = -92f
            lShoulderX = 28f; rShoulderX = 28f
            lElbowX = 56f; rElbowX = 56f
        } else {
            leftHipRotX = stride * 28f
            rightHipRotX = -stride * 28f
            leftKneeRotX = -max(0f, -stride) * 26f
            rightKneeRotX = -max(0f, stride) * 26f
            lShoulderX = -stride * 22f; rShoulderX = stride * 22f
            lElbowX = 14f + max(0f, -stride) * 16f
            rElbowX = 14f + max(0f, stride) * 16f
        }

        // Apply active Emote animation overlay
        when (emote) {
            AvatarEmote.WAVE -> {
                rShoulderX = 148f
                rRollZ = 24f + sin(emoteTimeSec * 11f) * 18f
                rElbowX = 22f + sin(emoteTimeSec * 11f) * 14f
                headTiltZ = -8f
            }
            AvatarEmote.DANCE -> {
                val beat = sin(emoteTimeSec * 7.5f)
                val beat2 = sin(emoteTimeSec * 15f)
                if (!isSeated) {
                    bounce += abs(beat) * 0.085f
                    leftHipRotX = beat * 24f
                    rightHipRotX = -beat * 24f
                    leftKneeRotX = -abs(beat) * 22f
                    rightKneeRotX = -abs(beat) * 22f
                }
                torsoRollZ = beat * 11f
                headTiltZ = -beat * 8f
                lShoulderX = 78f + beat * 46f
                rShoulderX = 78f - beat * 46f
                lElbowX = 58f + beat2 * 20f
                rElbowX = 58f - beat2 * 20f
                lRollZ = -22f; rRollZ = 22f
            }
            AvatarEmote.CLAP -> {
                val clap = sin(emoteTimeSec * 14f)
                lShoulderX = 54f; rShoulderX = 54f
                lElbowX = 64f; rElbowX = 64f
                lRollZ = 18f + clap * 14f
                rRollZ = -18f - clap * 14f
                bounce += max(0f, clap) * 0.018f
            }
            AvatarEmote.CHEER -> {
                val pump = sin(emoteTimeSec * 10f)
                lShoulderX = 154f + pump * 12f
                rShoulderX = 154f - pump * 12f
                lElbowX = 16f; rElbowX = 16f
                lRollZ = -22f; rRollZ = 22f
                if (!isSeated) bounce += abs(pump) * 0.065f
            }
            AvatarEmote.JUMP -> {
                if (!isSeated) {
                    val arc = abs(sin(emoteTimeSec * 5.8f))
                    bounce += arc * 0.42f
                    leftHipRotX = arc * 26f; rightHipRotX = arc * 26f
                    leftKneeRotX = -arc * 42f; rightKneeRotX = -arc * 42f
                }
                lShoulderX = 128f; rShoulderX = 128f
                lRollZ = -26f; rRollZ = 26f
                lElbowX = 20f; rElbowX = 20f
            }
            AvatarEmote.NONE -> {}
        }

        val hipY = baseY + (if (isSeated) 0.63f else (0.90f + bounce))

        Matrix.setIdentityM(rootMat, 0)
        Matrix.translateM(rootMat, 0, x, hipY, z)
        Matrix.rotateM(rootMat, 0, yawDeg, 0f, 1f, 0f)

        // 1. PELVIS & BELT
        drawScaled(sphere, shader, vpMatrix, rootMat, 0f, 0.01f, 0f, 0.33f, 0.19f, 0.22f, pantR, pantG, pantB, 0.04f, 0.25f)
        drawScaled(cylY, shader, vpMatrix, rootMat, 0f, 0.075f, 0f, 0.31f, 0.045f, 0.21f, 0.08f, 0.08f, 0.10f, 0.05f, 0.5f)
        drawScaled(unitBox, shader, vpMatrix, rootMat, 0f, 0.075f, -0.108f, 0.065f, 0.048f, 0.02f, accR, accG, accB, 0.55f, 0.9f)

        // 2. ARTICULATED LEGS
        drawLeg(shader, vpMatrix, cylY, sphere, -0.095f, leftHipRotX, leftKneeRotX, pantR, pantG, pantB, shoeR, shoeG, shoeB, accR, accG, accB)
        drawLeg(shader, vpMatrix, cylY, sphere, 0.095f, rightHipRotX, rightKneeRotX, pantR, pantG, pantB, shoeR, shoeG, shoeB, accR, accG, accB)

        // 3. SCULPTED ATHLETIC TORSO
        System.arraycopy(rootMat, 0, torsoMat, 0, 16)
        if (isSeated) Matrix.rotateM(torsoMat, 0, -7f, 1f, 0f, 0f)
        if (torsoRollZ != 0f) Matrix.rotateM(torsoMat, 0, torsoRollZ, 0f, 0f, 1f)

        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.18f, 0f, 0.29f, 0.22f, 0.20f, coatR * 0.94f, coatG * 0.94f, coatB * 0.96f, 0.05f, 0.30f)
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.36f, 0f, 0.36f, 0.24f, 0.22f, coatR, coatG, coatB, 0.06f, 0.35f)
        drawScaled(sphere, shader, vpMatrix, torsoMat, 0f, 0.46f, 0f, 0.39f, 0.16f, 0.23f, coatR, coatG, coatB, 0.06f, 0.35f)
        drawScaled(unitBox, shader, vpMatrix, torsoMat, 0f, 0.32f, -0.106f, 0.085f, 0.34f, 0.02f, shirtR, shirtG, shirtB, 0.08f, 0.2f)
        drawScaled(unitBox, shader, vpMatrix, torsoMat, 0f, 0.32f, -0.114f, 0.026f, 0.32f, 0.015f, accR, accG, accB, 0.72f, 0.85f)
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.505f, 0f, 0.16f, 0.05f, 0.16f, accR, accG, accB, 0.45f, 0.8f)

        // 4. ARTICULATED ARMS
        drawArm(shader, vpMatrix, cylY, sphere, -0.205f, lShoulderX, lElbowX, lRollZ, coatR, coatG, coatB, skinR, skinG, skinB, accR, accG, accB)
        drawArm(shader, vpMatrix, cylY, sphere, 0.205f, rShoulderX, rElbowX, rRollZ, coatR, coatG, coatB, skinR, skinG, skinB, accR, accG, accB)

        // 5. SEAMLESS NECK & HEAD
        drawScaled(cylY, shader, vpMatrix, torsoMat, 0f, 0.555f, 0f, 0.105f, 0.13f, 0.105f, skinR * 0.94f, skinG * 0.94f, skinB * 0.94f, 0.04f, 0.2f)

        System.arraycopy(torsoMat, 0, headMat, 0, 16)
        Matrix.translateM(headMat, 0, 0f, 0.675f, 0f)
        Matrix.rotateM(headMat, 0, pitchDeg, 1f, 0f, 0f)
        if (headTiltZ != 0f) Matrix.rotateM(headMat, 0, headTiltZ, 0f, 0f, 1f)

        drawScaled(sphere, shader, vpMatrix, headMat, 0f, 0f, 0f, 0.215f, 0.255f, 0.225f, skinR, skinG, skinB, 0.05f, 0.25f)
        drawScaled(sphere, shader, vpMatrix, headMat, -0.108f, -0.005f, 0.005f, 0.042f, 0.068f, 0.045f, skinR * 0.95f, skinG * 0.95f, skinB * 0.95f, 0.04f, 0.2f)
        drawScaled(sphere, shader, vpMatrix, headMat, 0.108f, -0.005f, 0.005f, 0.042f, 0.068f, 0.045f, skinR * 0.95f, skinG * 0.95f, skinB * 0.95f, 0.04f, 0.2f)

        drawScaled(sphere, shader, vpMatrix, headMat, 0f, 0.048f, 0.015f, 0.232f, 0.205f, 0.235f, hairR, hairG, hairB, 0.05f, 0.35f)
        drawScaled(sphere, shader, vpMatrix, headMat, 0f, 0.012f, 0.048f, 0.215f, 0.185f, 0.185f, hairR, hairG, hairB, 0.05f, 0.35f)
        drawScaled(sphere, shader, vpMatrix, headMat, 0f, 0.088f, -0.045f, 0.185f, 0.095f, 0.135f, hairR, hairG, hairB, 0.05f, 0.35f)

        drawScaled(unitBox, shader, vpMatrix, headMat, 0f, 0.012f, -0.106f, 0.152f, 0.046f, 0.028f, 0.06f, 0.07f, 0.11f, 0.14f, 0.95f)
        drawScaled(sphere, shader, vpMatrix, headMat, -0.040f, 0.012f, -0.118f, 0.026f, 0.022f, 0.016f, accR, accG, accB, 0.95f, 0.9f)
        drawScaled(sphere, shader, vpMatrix, headMat, 0.040f, 0.012f, -0.118f, 0.026f, 0.022f, 0.016f, accR, accG, accB, 0.95f, 0.9f)

        // 6. ALPHA-BLENDED FLOATING NAMEPLATE + LIVE CHAT SPEECH BUBBLE
        if (nameplateTexId != 0 || chatBubbleTexId != 0) {
            val toCamYaw = Math.toDegrees(atan2((camX - x).toDouble(), (camZ - z).toDouble())).toFloat()
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)

            val tagY = baseY + (if (isSeated) 1.62f else (1.96f + bounce))
            if (nameplateTexId != 0) {
                Matrix.setIdentityM(partMat, 0)
                Matrix.translateM(partMat, 0, x, tagY, z)
                Matrix.rotateM(partMat, 0, toCamYaw, 0f, 1f, 0f)
                Matrix.scaleM(partMat, 0, 0.72f, 0.21f, 1f)
                drawMeshRaw(unitPlane, shader, vpMatrix, partMat, 1f, 1f, 1f, 0f, 0f, nameplateTexId, unlit = true)
            }
            if (chatBubbleTexId != 0) {
                Matrix.setIdentityM(partMat, 0)
                Matrix.translateM(partMat, 0, x, tagY + 0.30f, z)
                Matrix.rotateM(partMat, 0, toCamYaw, 0f, 1f, 0f)
                Matrix.scaleM(partMat, 0, 1.38f, 0.34f, 1f)
                drawMeshRaw(unitPlane, shader, vpMatrix, partMat, 1f, 1f, 1f, 0f, 0f, chatBubbleTexId, unlit = true)
            }

            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    private fun drawLeg(
        shader: LitShader, vp: FloatArray, cylY: GlMesh, sphere: GlMesh,
        hipX: Float, hipRotX: Float, kneeRotX: Float,
        pantR: Float, pantG: Float, pantB: Float,
        shoeR: Float, shoeG: Float, shoeB: Float,
        accR: Float, accG: Float, accB: Float
    ) {
        System.arraycopy(rootMat, 0, jointMat, 0, 16)
        Matrix.translateM(jointMat, 0, hipX, -0.03f, 0f)
        Matrix.rotateM(jointMat, 0, hipRotX, 1f, 0f, 0f)

        drawScaled(cylY, shader, vp, jointMat, 0f, -0.205f, 0f, 0.130f, 0.41f, 0.135f, pantR, pantG, pantB, 0.04f, 0.25f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.41f, 0f, 0.122f, 0.122f, 0.122f, pantR * 1.06f, pantG * 1.06f, pantB * 1.06f, 0.04f, 0.25f)

        Matrix.translateM(jointMat, 0, 0f, -0.41f, 0f)
        Matrix.rotateM(jointMat, 0, kneeRotX, 1f, 0f, 0f)

        drawScaled(cylY, shader, vp, jointMat, 0f, -0.195f, 0f, 0.108f, 0.39f, 0.112f, pantR, pantG, pantB, 0.04f, 0.25f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.405f, -0.042f, 0.115f, 0.092f, 0.225f, shoeR, shoeG, shoeB, 0.06f, 0.45f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.435f, -0.042f, 0.120f, 0.036f, 0.235f, accR, accG, accB, 0.45f, 0.7f)
    }

    private fun drawArm(
        shader: LitShader, vp: FloatArray, cylY: GlMesh, sphere: GlMesh,
        shoulderX: Float, shoulderRotX: Float, elbowRotX: Float, outwardRollZ: Float,
        coatR: Float, coatG: Float, coatB: Float,
        skinR: Float, skinG: Float, skinB: Float,
        accR: Float, accG: Float, accB: Float
    ) {
        System.arraycopy(torsoMat, 0, jointMat, 0, 16)
        Matrix.translateM(jointMat, 0, shoulderX, 0.435f, 0f)
        drawScaled(sphere, shader, vp, jointMat, 0f, 0f, 0f, 0.118f, 0.118f, 0.118f, coatR, coatG, coatB, 0.06f, 0.35f)

        Matrix.rotateM(jointMat, 0, shoulderRotX, 1f, 0f, 0f)
        Matrix.rotateM(jointMat, 0, outwardRollZ, 0f, 0f, 1f)

        drawScaled(cylY, shader, vp, jointMat, 0f, -0.145f, 0f, 0.092f, 0.29f, 0.092f, coatR, coatG, coatB, 0.05f, 0.35f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.29f, 0f, 0.088f, 0.088f, 0.088f, coatR * 1.05f, coatG * 1.05f, coatB * 1.05f, 0.05f, 0.35f)

        Matrix.translateM(jointMat, 0, 0f, -0.29f, 0f)
        Matrix.rotateM(jointMat, 0, elbowRotX, 1f, 0f, 0f)

        drawScaled(cylY, shader, vp, jointMat, 0f, -0.125f, 0f, 0.080f, 0.25f, 0.080f, coatR * 0.95f, coatG * 0.95f, coatB * 0.98f, 0.05f, 0.35f)
        drawScaled(cylY, shader, vp, jointMat, 0f, -0.245f, 0f, 0.086f, 0.024f, 0.086f, accR, accG, accB, 0.65f, 0.8f)
        drawScaled(sphere, shader, vp, jointMat, 0f, -0.282f, 0f, 0.078f, 0.084f, 0.078f, skinR, skinG, skinB, 0.04f, 0.25f)
    }

    private fun drawScaled(
        mesh: GlMesh, shader: LitShader, vp: FloatArray, parent: FloatArray,
        lx: Float, ly: Float, lz: Float, sx: Float, sy: Float, sz: Float,
        r: Float, g: Float, b: Float, em: Float, spec: Float
    ) {
        System.arraycopy(parent, 0, partMat, 0, 16)
        Matrix.translateM(partMat, 0, lx, ly, lz)
        Matrix.scaleM(partMat, 0, sx, sy, sz)
        drawMeshRaw(mesh, shader, vp, partMat, r, g, b, em, spec, 0, false)
    }

    private fun drawMeshRaw(
        mesh: GlMesh, shader: LitShader, vp: FloatArray, model: FloatArray,
        r: Float, g: Float, b: Float, em: Float, spec: Float, texId: Int, unlit: Boolean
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

    fun createNameplateBitmap(name: String, isHostPeer: Boolean): Bitmap {
        val w = 384; val h = 112
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val c = Canvas(bmp)
        val accent = if (isHostPeer) 0xFFD8AB5C.toInt() else 0xFF00E5FF.toInt()

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDE0E101A.toInt() }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        val rect = RectF(8f, 8f, w - 8f, h - 8f)
        c.drawRoundRect(rect, 32f, 32f, bg)
        c.drawRoundRect(rect, 32f, 32f, stroke)

        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 42f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(name.take(14), w * 0.5f, 56f, txt)

        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 24f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(if (isHostPeer) "HOST" else "GUEST", w * 0.5f, 90f, sub)
        return bmp
    }

    fun createChatBubbleBitmap(message: String, isHostPeer: Boolean): Bitmap {
        val w = 640; val h = 156
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val c = Canvas(bmp)
        val accent = if (isHostPeer) 0xFFD8AB5C.toInt() else 0xFF00E5FF.toInt()

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0FFFFFF.toInt() }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        val rect = RectF(10f, 10f, w - 10f, h - 20f)
        c.drawRoundRect(rect, 38f, 38f, bg)
        c.drawRoundRect(rect, 38f, 38f, stroke)

        val clean = message.trim().replace('\n', ' ').take(42)
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF10131C.toInt()
            textSize = if (clean.length > 26) 32f else 38f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(clean, w * 0.5f, 88f, txt)
        return bmp
    }
}
