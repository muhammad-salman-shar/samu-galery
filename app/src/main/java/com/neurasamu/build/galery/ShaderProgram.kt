package com.neurasamu.build.galery

import android.opengl.GLES11Ext
import android.opengl.GLES20

class LitShader {
    val programId: Int

    val aPos: Int
    val aNormal: Int
    val aUv: Int

    val uMvp: Int
    val uModel: Int
    val uBaseColor: Int
    val uUseTexture: Int
    val uTexture: Int
    val uEmissive: Int
    val uSpecular: Int
    val uUnlit: Int
    val uCameraPos: Int
    val uAmbientColor: Int
    val uSunDir: Int
    val uSunColor: Int
    val uFogColor: Int
    val uFogNear: Int
    val uFogFar: Int
    val uLightPos: Int
    val uLightColor: Int
    val uLightIntensity: Int

    init {
        val vs = """
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec2 aUv;

            uniform mat4 uMvp;
            uniform mat4 uModel;

            varying vec3 vWorldPos;
            varying vec3 vNormal;
            varying vec2 vUv;

            void main() {
                vec4 worldPos = uModel * vec4(aPos, 1.0);
                vWorldPos = worldPos.xyz;
                vNormal = normalize(mat3(uModel) * aNormal);
                vUv = aUv;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """.trimIndent()

        val fs = """
            precision mediump float;

            varying vec3 vWorldPos;
            varying vec3 vNormal;
            varying vec2 vUv;

            uniform vec4 uBaseColor;
            uniform float uUseTexture;
            uniform sampler2D uTexture;
            uniform float uEmissive;
            uniform float uSpecular;
            uniform float uUnlit;
            uniform vec3 uCameraPos;
            uniform vec3 uAmbientColor;
            uniform vec3 uSunDir;
            uniform vec3 uSunColor;
            uniform vec3 uFogColor;
            uniform float uFogNear;
            uniform float uFogFar;
            uniform vec3 uLightPos;
            uniform vec3 uLightColor;
            uniform float uLightIntensity;

            void main() {
                vec4 texel = (uUseTexture > 0.5) ? texture2D(uTexture, vUv) : vec4(1.0);
                vec3 albedo = uBaseColor.rgb * texel.rgb;
                float alpha = uBaseColor.a * texel.a;

                vec3 color;
                if (uUnlit > 0.5) {
                    // True-color sharp display for framed photos & signage (zero Day/Night light washout!)
                    color = albedo;
                } else {
                    vec3 n = normalize(vNormal);
                    vec3 viewDir = normalize(uCameraPos - vWorldPos);

                    float ndl = max(dot(n, normalize(uSunDir)), 0.0);
                    vec3 lighting = uAmbientColor + uSunColor * ndl;

                    vec3 toLight = uLightPos - vWorldPos;
                    float dist = length(toLight);
                    vec3 lDir = toLight / max(dist, 0.001);
                    float atten = uLightIntensity / (1.0 + 0.07 * dist + 0.018 * dist * dist);
                    float diff = max(dot(n, lDir), 0.0);
                    lighting += uLightColor * diff * atten;

                    if (uSpecular > 0.01) {
                        vec3 halfVec = normalize(lDir + viewDir);
                        float spec = pow(max(dot(n, halfVec), 0.0), 28.0) * uSpecular;
                        lighting += uLightColor * spec * atten * 0.7;
                    }

                    color = albedo * lighting + albedo * uEmissive;
                }

                float camDist = length(uCameraPos - vWorldPos);
                float fogFactor = clamp((camDist - uFogNear) / max(uFogFar - uFogNear, 0.1), 0.0, 1.0);
                color = mix(color, uFogColor, fogFactor);

                gl_FragColor = vec4(color, alpha);
            }
        """.trimIndent()

        programId = compileProgram(vs, fs)
        aPos = GLES20.glGetAttribLocation(programId, "aPos")
        aNormal = GLES20.glGetAttribLocation(programId, "aNormal")
        aUv = GLES20.glGetAttribLocation(programId, "aUv")

        uMvp = GLES20.glGetUniformLocation(programId, "uMvp")
        uModel = GLES20.glGetUniformLocation(programId, "uModel")
        uBaseColor = GLES20.glGetUniformLocation(programId, "uBaseColor")
        uUseTexture = GLES20.glGetUniformLocation(programId, "uUseTexture")
        uTexture = GLES20.glGetUniformLocation(programId, "uTexture")
        uEmissive = GLES20.glGetUniformLocation(programId, "uEmissive")
        uSpecular = GLES20.glGetUniformLocation(programId, "uSpecular")
        uUnlit = GLES20.glGetUniformLocation(programId, "uUnlit")
        uCameraPos = GLES20.glGetUniformLocation(programId, "uCameraPos")
        uAmbientColor = GLES20.glGetUniformLocation(programId, "uAmbientColor")
        uSunDir = GLES20.glGetUniformLocation(programId, "uSunDir")
        uSunColor = GLES20.glGetUniformLocation(programId, "uSunColor")
        uFogColor = GLES20.glGetUniformLocation(programId, "uFogColor")
        uFogNear = GLES20.glGetUniformLocation(programId, "uFogNear")
        uFogFar = GLES20.glGetUniformLocation(programId, "uFogFar")
        uLightPos = GLES20.glGetUniformLocation(programId, "uLightPos")
        uLightColor = GLES20.glGetUniformLocation(programId, "uLightColor")
        uLightIntensity = GLES20.glGetUniformLocation(programId, "uLightIntensity")
    }

    fun use() {
        GLES20.glUseProgram(programId)
    }

    fun release() {
        GLES20.glDeleteProgram(programId)
    }
}

class VideoOesShader {
    val programId: Int
    val aPos: Int
    val aUv: Int
    val uMvp: Int
    val uTexMatrix: Int
    val uTexture: Int
    val uGlare: Int

    init {
        val vs = """
            attribute vec3 aPos;
            attribute vec2 aUv;
            uniform mat4 uMvp;
            uniform mat4 uTexMatrix;
            varying vec2 vUv;
            varying vec2 vRawUv;
            void main() {
                vRawUv = aUv;
                vUv = (uTexMatrix * vec4(aUv.x, 1.0 - aUv.y, 0.0, 1.0)).xy;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """.trimIndent()

        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vUv;
            varying vec2 vRawUv;
            uniform samplerExternalOES uTexture;
            uniform float uGlare;
            void main() {
                vec3 col = texture2D(uTexture, vUv).rgb;
                if (uGlare > 0.01) {
                    float leftWash = pow(max(0.0, 1.0 - vRawUv.x * 1.15), 1.6);
                    float streak = exp(-pow((vRawUv.x * 0.85 + vRawUv.y * 0.45 - 0.52) * 4.2, 2.0));
                    vec3 bulbCol = vec3(1.0, 0.94, 0.82);
                    float glareAmt = clamp((leftWash * 0.40 + streak * 0.28 + 0.10) * uGlare, 0.0, 0.52);
                    col = mix(col, bulbCol, glareAmt);
                }
                gl_FragColor = vec4(col, 1.0);
            }
        """.trimIndent()

        programId = compileProgram(vs, fs)
        aPos = GLES20.glGetAttribLocation(programId, "aPos")
        aUv = GLES20.glGetAttribLocation(programId, "aUv")
        uMvp = GLES20.glGetUniformLocation(programId, "uMvp")
        uTexMatrix = GLES20.glGetUniformLocation(programId, "uTexMatrix")
        uTexture = GLES20.glGetUniformLocation(programId, "uTexture")
        uGlare = GLES20.glGetUniformLocation(programId, "uGlare")
    }

    fun use() {
        GLES20.glUseProgram(programId)
    }

    fun bindExternalTexture(texId: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glUniform1i(uTexture, 0)
    }

    fun release() {
        GLES20.glDeleteProgram(programId)
    }
}

private fun compileProgram(vsSrc: String, fsSrc: String): Int {
    val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
    val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
    val prog = GLES20.glCreateProgram()
    GLES20.glAttachShader(prog, vs)
    GLES20.glAttachShader(prog, fs)
    GLES20.glLinkProgram(prog)
    val status = IntArray(1)
    GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
    GLES20.glDeleteShader(vs)
    GLES20.glDeleteShader(fs)
    if (status[0] == 0) {
        val log = GLES20.glGetProgramInfoLog(prog)
        GLES20.glDeleteProgram(prog)
        throw RuntimeException("GL Program link failed: $log")
    }
    return prog
}

private fun compileShader(type: Int, src: String): Int {
    val id = GLES20.glCreateShader(type)
    GLES20.glShaderSource(id, src)
    GLES20.glCompileShader(id)
    val status = IntArray(1)
    GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0)
    if (status[0] == 0) {
        val log = GLES20.glGetShaderInfoLog(id)
        GLES20.glDeleteShader(id)
        throw RuntimeException("GL Shader compile failed: $log")
    }
    return id
}
