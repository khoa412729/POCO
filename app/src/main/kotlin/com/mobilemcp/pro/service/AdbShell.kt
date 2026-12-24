package com.mobilemcp.pro.service

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import io.github.muntashirakon.adb.AbsAdbConnectionManager

/** One command over the wireless ADB link, with its exit status. */
internal object AdbShell {
    private data class ShellResult(val stdout:String,val stderr:String,val exit:Int){
        val message:String get()=listOf(stdout,stderr).filter{it.isNotBlank()}.joinToString("\n")
    }
    // Shell protocol v2 has an explicit EXIT frame: no dependence on legacy EOF.
    private fun shell(m:AbsAdbConnectionManager,command:String):ShellResult =
        m.openStream("shell,v2,raw:$command").use{stream->
            val input=DataInputStream(stream.openInputStream())
            val stdout=ByteArrayOutputStream()
            val stderr=ByteArrayOutputStream()
            val head=ByteArray(5)
            while(true){
                input.readFully(head)
                val id=head[0].toInt() and 255
                val size=ByteBuffer.wrap(head,1,4).order(ByteOrder.LITTLE_ENDIAN).int
                check(size>=0){"Invalid ADB shell packet length"}
                val data=ByteArray(size)
                input.readFully(data)
                when(id){
                    1->stdout.write(data)
                    2->stderr.write(data)
                    3->{
                        check(size==1){"Invalid ADB exit packet"}
                        return ShellResult(stdout.toString("UTF-8").trim(),stderr.toString("UTF-8").trim(),data[0].toInt() and 255)
                    }
                    else->error("Unexpected ADB shell packet: $id")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Missing exit frame")
        }
    // For the read-only identity probe, wait for an explicit success marker.
    // Keep the peer open until this reader closes so a fast exit cannot discard queued data.
    fun identity(m:AbsAdbConnectionManager):String {
        val marker="DP_"+UUID.randomUUID().toString()
        val command="id && echo $marker; read -t 2 reply"
        return m.openStream("shell,v2,raw:$command").use { stream ->
            val input=DataInputStream(stream.openInputStream())
            val stdout=ByteArrayOutputStream()
            while(true) {
                RequestDeadline.checkTime()
                val channel=input.readUnsignedByte()
                val size=Integer.reverseBytes(input.readInt())
                require(size>=0)
                val payload=ByteArray(size)
                input.readFully(payload)
                when(channel) {
                    1 -> {
                        stdout.write(payload)
                        val lines=stdout.toString("UTF-8").trimEnd().lines()
                        if(lines.last()==marker) return@use lines.dropLast(1).joinToString("\n")
                    }
                    2 -> error("Identity probe reported an error")
                    3 -> throw java.io.EOFException("Missing identity marker")
                    else -> error("Unexpected identity frame")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Missing identity")
        }
    }

    fun run(m:AbsAdbConnectionManager,command:String):String {
        val r=shell(m,command);check(r.exit==0){r.message};return r.stdout
    }
}
