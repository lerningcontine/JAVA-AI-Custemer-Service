import axios from 'axios'
import JSEncrypt from 'jsencrypt'

const API_BASE = import.meta.env.VITE_API_BASE_URL || '/api'

// 获取后端 RSA 公钥（网关白名单接口，无需登录）。每次现取，后端重启生成新临时密钥时也能立即生效
async function fetchPublicKey() {
  const res = await axios.get(`${API_BASE}/user_into/public-key`, { timeout: 5000 })
  return res?.data?.data?.publicKey || ''
}

/**
 * 用后端 RSA 公钥加密密码（RSA/ECB/PKCS1Padding，与后端 PasswordCryptoService 一致）。
 * 返回 { value, encrypted }：
 *   - 加密成功：value 为 Base64 密文，encrypted=true
 *   - 公钥获取失败/加密失败：降级为明文，encrypted=false（后端兼容明文，保证登录可用）
 */
export async function encryptPassword(plainPassword) {
  if (!plainPassword) {
    return { value: plainPassword, encrypted: false }
  }
  try {
    const publicKey = await fetchPublicKey()
    if (!publicKey) throw new Error('公钥为空')
    const encryptor = new JSEncrypt()
    encryptor.setPublicKey(publicKey)
    const cipher = encryptor.encrypt(String(plainPassword))
    if (!cipher) throw new Error('加密失败')
    return { value: cipher, encrypted: true }
  } catch (e) {
    console.warn('[rsa] 获取公钥或加密失败，降级为明文提交：', e?.message || e)
    return { value: plainPassword, encrypted: false }
  }
}
