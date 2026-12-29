// The Secure Enclave key of a Mac, for `enclave.rs`, which says why this is Swift.
//
// Nothing here is a secret: the key's representation opens only in the Secure Enclave that made it,
// and the private key never leaves that chip.

import CryptoKit
import Foundation
import LocalAuthentication
import Security

// The answers, the same numbers as in `enclave.rs`.
private let ok: Int32 = 0
private let cancelled: Int32 = 1
private let unavailable: Int32 = 2
private let locked: Int32 = 3
private let gone: Int32 = 4
private let failed: Int32 = 5

/// The key may be used on this Mac only, while it is unlocked, after Touch ID or the Mac's password.
private func access() -> SecAccessControl? {
  SecAccessControlCreateWithFlags(
    nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, [.privateKeyUsage, .userPresence], nil)
}

/// How this Mac asks, without asking: 0 not at all, 1 for the password, 2 for Touch ID.
@_cdecl("zerohead_enclave_ways")
public func zeroheadEnclaveWays() -> Int32 {
  guard SecureEnclave.isAvailable else { return 0 }
  let context = LAContext()
  defer { context.invalidate() }
  if context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) { return 2 }
  if context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) { return 1 }
  return 0
}

/// Makes a key. Writes its representation to `key` and its public half (65 bytes) to `publicKey`.
@_cdecl("zerohead_enclave_create")
public func zeroheadEnclaveCreate(
  _ key: UnsafeMutablePointer<UInt8>, _ capacity: Int, _ length: UnsafeMutablePointer<Int>,
  _ publicKey: UnsafeMutablePointer<UInt8>
) -> Int32 {
  guard SecureEnclave.isAvailable, let access = access() else { return unavailable }
  guard let made = try? SecureEnclave.P256.Signing.PrivateKey(accessControl: access) else {
    return failed
  }
  let representation = made.dataRepresentation
  let point = made.publicKey.x963Representation
  guard representation.count <= capacity, point.count == 65 else { return failed }
  representation.copyBytes(to: key, count: representation.count)
  point.copyBytes(to: publicKey, count: point.count)
  length.pointee = representation.count
  return ok
}

/// What the person answered, handed from the system's own queue to the thread that waits.
private final class Answer: @unchecked Sendable {
  var given = false
  var error: Error?
}

/// Asks the person once, then signs every message. The messages lie one after the other, with
/// their lengths in `lengths`. Writes 64 bytes for each to `signatures`.
@_cdecl("zerohead_enclave_sign")
public func zeroheadEnclaveSign(
  _ key: UnsafePointer<UInt8>, _ keyLength: Int,
  _ reason: UnsafePointer<UInt8>, _ reasonLength: Int,
  _ messages: UnsafePointer<UInt8>, _ lengths: UnsafePointer<Int>, _ count: Int,
  _ signatures: UnsafeMutablePointer<UInt8>
) -> Int32 {
  guard SecureEnclave.isAvailable, let access = access() else { return unavailable }
  let words = String(decoding: UnsafeBufferPointer(start: reason, count: reasonLength), as: UTF8.self)

  let context = LAContext()
  // A yes that was given for something else, such as unlocking the Mac, never counts here.
  context.touchIDAuthenticationAllowableReuseDuration = 0
  // Should the key ask again by itself, it asks with the same words.
  context.localizedReason = words
  defer { context.invalidate() }

  // Opening the representation asks nothing. It fails when another Mac made the key.
  let representation = Data(bytes: key, count: keyLength)
  guard
    let signer = try? SecureEnclave.P256.Signing.PrivateKey(
      dataRepresentation: representation, authenticationContext: context)
  else { return gone }

  let answer = Answer()
  let answered = DispatchSemaphore(value: 0)
  context.evaluateAccessControl(access, operation: .useKeySign, localizedReason: words) {
    given, error in
    answer.given = given
    answer.error = error
    answered.signal()
  }
  answered.wait()
  guard answer.given else { return outcome(answer.error) }

  var start = 0
  for index in 0..<count {
    let message = Data(bytes: messages + start, count: lengths[index])
    start += lengths[index]
    do {
      let signature = try signer.signature(for: message).rawRepresentation
      guard signature.count == 64 else { return failed }
      signature.copyBytes(to: signatures + index * 64, count: 64)
    } catch {
      return outcome(error)
    }
  }
  return ok
}

private func outcome(_ error: Error?) -> Int32 {
  guard let error = error as? LAError else { return failed }
  switch error.code {
  case .userCancel, .appCancel, .systemCancel, .userFallback, .authenticationFailed:
    return cancelled
  case .biometryLockout:
    return locked
  case .passcodeNotSet, .notInteractive, .biometryNotAvailable, .biometryNotEnrolled:
    return unavailable
  default:
    return failed
  }
}
