/*
 * mdns — packing due questions into query datagrams.
 */
package com.happycodelucky.mdns.browser.internal.querier

import com.happycodelucky.mdns.internal.dns.DnsMessage
import com.happycodelucky.mdns.internal.dns.DnsQuestion
import com.happycodelucky.mdns.internal.dns.DnsRecord
import com.happycodelucky.mdns.internal.dns.encodedSize

private const val HEADER_BYTES = 12

// QTYPE + QCLASS after the encoded name, plus the name's terminating zero byte.
private const val QUESTION_OVERHEAD = 5

/**
 * Pack [due] questions — each with the known answers to send alongside it — into
 * query messages no larger than [maxPacketSize] bytes.
 *
 * Known answers that don't fit are dropped rather than continued in a TC-flagged
 * follow-up (RFC 6762 §7.2): responders then just answer a little redundantly,
 * which costs a packet, never a missed service.
 */
internal fun packQueries(due: List<Pair<DnsQuestion, List<DnsRecord>>>, maxPacketSize: Int): List<DnsMessage> {
    if (due.isEmpty()) return emptyList()
    val packets = mutableListOf<DnsMessage>()
    var questions = mutableListOf<DnsQuestion>()
    var answers = mutableListOf<DnsRecord>()
    var size = HEADER_BYTES
    for ((question, known) in due) {
        val questionSize = question.name.labels.sumOf { it.encodeToByteArray().size + 1 } + QUESTION_OVERHEAD
        if (questions.isNotEmpty() && size + questionSize > maxPacketSize) {
            packets += DnsMessage(isResponse = false, questions = questions, answers = answers)
            questions = mutableListOf()
            answers = mutableListOf()
            size = HEADER_BYTES
        }
        questions += question
        size += questionSize
        val fitting =
            known.map { it to encodedSize(it) }.takeWhile { (_, bytes) ->
                (size + bytes <= maxPacketSize).also {
                    if (it) {
                        size +=
                            bytes
                    }
                }
            }
        answers += fitting.map { it.first }
    }
    packets += DnsMessage(isResponse = false, questions = questions, answers = answers)
    return packets
}
