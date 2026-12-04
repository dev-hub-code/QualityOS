package com.qualityos.common.event;

import java.util.UUID;

/** Published once a decision is committed, for whatever an approval holds back to be carried out. */
public record ApprovalDecided(UUID requestId) {
}
