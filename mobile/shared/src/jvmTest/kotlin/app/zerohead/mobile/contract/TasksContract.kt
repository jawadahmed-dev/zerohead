package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment

class TasksContract : Contract("Task" to Task.serializer(), "TaskComment" to TaskComment.serializer(), "Run" to Run.serializer())
