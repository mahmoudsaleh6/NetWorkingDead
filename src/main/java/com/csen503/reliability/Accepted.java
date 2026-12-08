package com.csen503.reliability;
import com.csen503.model.Message;
/** FROZEN. stored = the message as stored (with serverSeq). duplicate = msgId was already stored earlier. */
public record Accepted(Message stored, boolean duplicate) {}
