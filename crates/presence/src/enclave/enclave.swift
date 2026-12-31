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
  guard SecureEnclave.isAvailable else {
    lastError = "SecureEnclave.isAvailable is false"
    return 0
  }
  let context = LAContext()
  defer { context.invalidate() }
  if context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) { return 2 }
  var error: NSError?
  if context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) { return 1 }
  note(error)
  return 0
}

/// Makes a key. Writes its representation to `key` and its public half (65 bytes) to `publicKey`.
@_cdecl("zerohead_enclave_create")
public func zeroheadEnclaveCreate(
  _ key: UnsafeMutablePointer<UInt8>, _ capacity: Int, _ length: UnsafeMutablePointer<Int>,
  _ publicKey: UnsafeMutablePointer<UInt8>
) -> Int32 {
  guard SecureEnclave.isAvailable, let access = access() else { return unavailable }
  // It asks nobody, so whatever goes wrong here is this Mac's: a program without the right to use the
  // chip, for example. An approval password still works then.
  let made: SecureEnclave.P256.Signing.PrivateKey
  do {
    made = try SecureEnclave.P256.Signing.PrivateKey(accessControl: access)
  } catch {
    note(error)
    return unavailable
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
  func openKey() throws -> SecureEnclave.P256.Signing.PrivateKey {
    try SecureEnclave.P256.Signing.PrivateKey(
      dataRepresentation: representation, authenticationContext: context)
  }
  let signer: SecureEnclave.P256.Signing.PrivateKey
  do {
    signer = try openKey()
  } catch {
    note(error)
    // CryptoKit does not distinguish a lost key from a chip that cannot work just now.
    // Check that it can make and reopen a fresh key without asking, then retry ours.
    do {
      let probe = try SecureEnclave.P256.Signing.PrivateKey(accessControl: access)
      _ = try SecureEnclave.P256.Signing.PrivateKey(dataRepresentation: probe.dataRepresentation)
    } catch {
      note(error)
      return unavailable
    }
    do {
      signer = try openKey()
    } catch {
      note(error)
      return gone
    }
  }

  let answer = Answer()
  let answered = DispatchSemaphore(value: 0)
  context.evaluateAccessControl(access, operation: .useKeySign, localizedReason: words) {
    given, error in
    answer.given = given
    answer.error = error
    answered.signal()
  }
  answered.wait()
  guard answer.given else {
    note(answer.error)
    return outcome(answer.error)
  }

  var start = 0
  for index in 0..<count {
    let message = Data(bytes: messages + start, count: lengths[index])
    start += lengths[index]
    do {
      let signature = try signer.signature(for: message).rawRepresentation
      guard signature.count == 64 else { return failed }
      signature.copyBytes(to: signatures + index * 64, count: 64)
    } catch {
      note(error)
      return outcome(error)
    }
  }
  return ok
}

/// The last error as the system gave it, for `this_mac_asks`, which is the only one to read it.
private var lastError = ""

private func note(_ error: Error?) {
  guard let error else {
    lastError = "no error was given"
    return
  }
  let general = error as NSError
  lastError = "\(general.domain) \(general.code), \(String(describing: error))"
}

/// Writes the last error to `text`, as much of it as fits, and gives its length.
@_cdecl("zerohead_enclave_last_error")
public func zeroheadEnclaveLastError(_ text: UnsafeMutablePointer<UInt8>, _ capacity: Int) -> Int {
  let bytes = Array(lastError.utf8.prefix(capacity))
  for (index, byte) in bytes.enumerated() { text[index] = byte }
  return bytes.count
}

/// What an error means for the person. LocalAuthentication, the Security framework below CryptoKit and
/// CryptoKit itself each have errors of their own, and which one arrives is not documented.
private func outcome(_ error: Error?, depth: Int = 0) -> Int32 {
  guard let error, depth < 4 else { return failed }
  if let error = error as? LAError {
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
  if let error = error as? CryptoKitError {
    if case .underlyingCoreCryptoError(let code) = error { return outcome(status: Int(code)) }
    return failed
  }
  let general = error as NSError
  if general.domain == NSOSStatusErrorDomain {
    let known = outcome(status: general.code)
    if known != failed { return known }
  }
  return outcome(general.userInfo[NSUnderlyingErrorKey] as? Error, depth: depth + 1)
}

/// The numbers of the Security framework (`SecBase.h`).
private func outcome(status: Int) -> Int32 {
  switch status {
  case Int(errSecUserCanceled), Int(errSecAuthFailed): return cancelled
  case Int(errSecInteractionNotAllowed): return unavailable
  default: return failed
  }
}
