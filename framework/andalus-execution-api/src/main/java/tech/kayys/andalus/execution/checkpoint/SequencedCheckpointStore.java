package tech.kayys.andalus.execution.checkpoint;

/**
 * Checkpoint store that allocates sequence numbers inside its atomic append.
 * Implementations must return the same checkpoint for an identical replay of
 * a checkpoint ID and reject conflicting reuse of that ID.
 */
public interface SequencedCheckpointStore extends CheckpointStore {

    ExecutionCheckpoint append(CheckpointDraft draft);
}
