package dev.rimeissner.motte.encoding

actual fun ByteArray.keccak(): ByteArray = Keccak.keccak256(this)
